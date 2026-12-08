package com.example.modules.character

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.sqrt

data class GlbTriangle(
    val i0: Int,
    val i1: Int,
    val i2: Int,
    val nx: Float,
    val ny: Float,
    val nz: Float,
)

data class GlbModelMesh(
    val modelName: String,
    val positionsXyz: FloatArray,
    val triangles: List<GlbTriangle>,
    val sourceVertexCount: Int,
    val sourceTriangleCount: Int,
    val byteSize: Int,
) {
    val renderedTriangleCount: Int get() = triangles.size
}

sealed interface GlbLoadResult {
    data class Success(val mesh: GlbModelMesh) : GlbLoadResult
    data class Failure(val reason: String) : GlbLoadResult
}

/**
 * Lightweight, thermal-safe glTF 2.0 binary (.glb) parser built on ByteBuffer + Moshi.
 * Caps file size and triangle density so external 3D models never lag or overheat the device.
 */
object GlbModelLoader {
    const val BUNDLED_ASSET_PATH = "models/nexio_companion.glb"
    private const val GLB_MAGIC = 0x46546C67 // "glTF"
    private const val CHUNK_TYPE_JSON = 0x4E4F534A // "JSON"
    private const val CHUNK_TYPE_BIN = 0x004E4942 // "BIN\0"
    private const val MAX_FILE_BYTES = 24 * 1024 * 1024 // 24 MB per model cap
    private const val MAX_SOURCE_VERTICES = 150_000
    private const val MAX_RENDER_TRIANGLES = 1_400

    private val moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java),
    )

    fun loadFromAssets(context: Context, assetPath: String = BUNDLED_ASSET_PATH): GlbLoadResult =
        runCatching {
            val bytes = context.assets.open(assetPath).use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_FILE_BYTES) {
                        return GlbLoadResult.Failure("Bundled .glb exceeds 24 MB thermal cap.")
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
            parseBytes(bytes, defaultName = "NEXIO Companion (.glb)")
        }.getOrElse { err ->
            GlbLoadResult.Failure(err.message ?: "Bundled .glb asset unavailable.")
        }

    fun loadFromUri(context: Context, uri: Uri): GlbLoadResult =
        runCatching {
            val displayName = resolveDisplayName(context, uri) ?: "Local .glb Model"
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_FILE_BYTES) {
                        return GlbLoadResult.Failure("Selected .glb exceeds 24 MB safe render budget.")
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            } ?: return GlbLoadResult.Failure("Unable to open selected .glb file.")
            parseBytes(bytes, defaultName = displayName)
        }.getOrElse { err ->
            GlbLoadResult.Failure(err.message ?: "Unable to read .glb asset.")
        }

    @Suppress("UNCHECKED_CAST")
    fun parseBytes(bytes: ByteArray, defaultName: String = "NEXIO 3D Model"): GlbLoadResult {
        if (bytes.size < 20) {
            return GlbLoadResult.Failure("Invalid .glb file (too short).")
        }

        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buffer.int
        val version = buffer.int
        val length = buffer.int

        if (magic != GLB_MAGIC || version != 2) {
            return GlbLoadResult.Failure("Unsupported file format (expected glTF 2.0 .glb).")
        }
        if (length > bytes.size || length < 20) {
            return GlbLoadResult.Failure("Corrupted .glb header length.")
        }

        var jsonText: String? = null
        var binOffset = -1
        var binLength = 0

        var cursor = 12
        while (cursor + 8 <= length) {
            buffer.position(cursor)
            val chunkLen = buffer.int
            val chunkType = buffer.int
            val dataStart = cursor + 8
            if (chunkLen < 0 || dataStart + chunkLen > length) {
                return GlbLoadResult.Failure("Invalid .glb chunk bounds.")
            }
            when (chunkType) {
                CHUNK_TYPE_JSON -> {
                    jsonText = String(bytes, dataStart, chunkLen, Charsets.UTF_8)
                }
                CHUNK_TYPE_BIN -> {
                    binOffset = dataStart
                    binLength = chunkLen
                }
            }
            cursor = dataStart + chunkLen
        }

        val rawJson = jsonText ?: return GlbLoadResult.Failure("Missing glTF JSON chunk.")
        if (binOffset < 0 || binLength <= 0) {
            return GlbLoadResult.Failure("Missing glTF binary geometry chunk.")
        }

        val root = runCatching { mapAdapter.fromJson(rawJson) }.getOrNull()
            ?: return GlbLoadResult.Failure("Malformed glTF JSON payload.")

        val meshes = root["meshes"] as? List<Map<String, Any?>>
            ?: return GlbLoadResult.Failure("No meshes found inside .glb.")
        val accessors = root["accessors"] as? List<Map<String, Any?>>
            ?: return GlbLoadResult.Failure("Missing glTF accessors.")
        val bufferViews = root["bufferViews"] as? List<Map<String, Any?>>
            ?: return GlbLoadResult.Failure("Missing glTF bufferViews.")

        val allPositions = ArrayList<Float>()
        val allIndices = ArrayList<Int>()
        var parsedMeshName: String? = null

        for (mesh in meshes) {
            if (parsedMeshName == null) {
                parsedMeshName = (mesh["name"] as? String)?.takeIf { it.isNotBlank() }
            }
            val primitives = mesh["primitives"] as? List<Map<String, Any?>> ?: continue
            for (prim in primitives) {
                val mode = (prim["mode"] as? Number)?.toInt() ?: 4 // 4 = TRIANGLES
                if (mode != 4) continue

                val attrs = prim["attributes"] as? Map<String, Any?> ?: continue
                val posAccIdx = (attrs["POSITION"] as? Number)?.toInt() ?: continue
                val posAcc = accessors.getOrNull(posAccIdx) ?: continue
                val posBvIdx = (posAcc["bufferView"] as? Number)?.toInt() ?: continue
                val posBv = bufferViews.getOrNull(posBvIdx) ?: continue
                val componentType = (posAcc["componentType"] as? Number)?.toInt() ?: continue
                if (componentType != 5126) continue // FLOAT

                val count = ((posAcc["count"] as? Number)?.toInt() ?: continue)
                    .coerceIn(0, MAX_SOURCE_VERTICES)
                if (count <= 0) continue
                val accOffset = ((posAcc["byteOffset"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
                val bvOffset = ((posBv["byteOffset"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
                val stride = ((posBv["byteStride"] as? Number)?.toInt() ?: 12).coerceIn(12, 256)

                val baseVertex = allPositions.size / 3
                val startByte = binOffset + bvOffset + accOffset
                if (startByte < binOffset || startByte >= binOffset + binLength) continue
                for (v in 0 until count) {
                    if ((allPositions.size / 3) >= MAX_SOURCE_VERTICES) break
                    val off = startByte + v * stride
                    if (off + 12 > binOffset + binLength) break
                    buffer.position(off)
                    allPositions.add(buffer.float)
                    allPositions.add(buffer.float)
                    allPositions.add(buffer.float)
                }
                val addedVerts = (allPositions.size / 3) - baseVertex

                val idxAccIdx = (prim["indices"] as? Number)?.toInt()
                if (idxAccIdx != null) {
                    val idxAcc = accessors.getOrNull(idxAccIdx) ?: continue
                    val idxBvIdx = (idxAcc["bufferView"] as? Number)?.toInt() ?: continue
                    val idxBv = bufferViews.getOrNull(idxBvIdx) ?: continue
                    val idxType = (idxAcc["componentType"] as? Number)?.toInt() ?: continue
                    val idxCount = ((idxAcc["count"] as? Number)?.toInt() ?: continue)
                        .coerceIn(0, MAX_SOURCE_VERTICES * 3)
                    val idxAccOffset = ((idxAcc["byteOffset"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
                    val idxBvOffset = ((idxBv["byteOffset"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
                    val idxStart = binOffset + idxBvOffset + idxAccOffset
                    if (idxStart < binOffset || idxStart >= binOffset + binLength) continue

                    for (k in 0 until idxCount) {
                        val idxVal = when (idxType) {
                            5121 -> { // UNSIGNED_BYTE
                                if (idxStart + k >= binOffset + binLength) break
                                bytes[idxStart + k].toInt() and 0xFF
                            }
                            5123 -> { // UNSIGNED_SHORT
                                val off = idxStart + k * 2
                                if (off + 2 > binOffset + binLength) break
                                buffer.position(off)
                                buffer.short.toInt() and 0xFFFF
                            }
                            5125 -> { // UNSIGNED_INT
                                val off = idxStart + k * 4
                                if (off + 4 > binOffset + binLength) break
                                buffer.position(off)
                                buffer.int
                            }
                            else -> break
                        }
                        allIndices.add(baseVertex + idxVal)
                    }
                } else {
                    for (k in 0 until (addedVerts - (addedVerts % 3))) {
                        allIndices.add(baseVertex + k)
                    }
                }
            }
        }

        val totalVertices = allPositions.size / 3
        val totalTriangles = allIndices.size / 3
        if (totalVertices < 3 || totalTriangles < 1) {
            return GlbLoadResult.Failure("No renderable triangle geometry found in .glb.")
        }

        // Normalize bounding sphere cleanly into [-1, 1]
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY

        for (i in 0 until totalVertices) {
            val x = allPositions[i * 3]
            val y = allPositions[i * 3 + 1]
            val z = allPositions[i * 3 + 2]
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (z < minZ) minZ = z
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            if (z > maxZ) maxZ = z
        }

        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        val maxSpan = max(maxX - minX, max(maxY - minY, maxZ - minZ)).coerceAtLeast(1e-4f)
        val normScale = 1.85f / maxSpan

        val normPos = FloatArray(allPositions.size)
        for (i in 0 until totalVertices) {
            normPos[i * 3] = (allPositions[i * 3] - cx) * normScale
            normPos[i * 3 + 1] = (allPositions[i * 3 + 1] - cy) * normScale
            normPos[i * 3 + 2] = (allPositions[i * 3 + 2] - cz) * normScale
        }

        // Thermal-safe triangle decimation stride for ultra-dense external meshes
        val triStep = max(1, (totalTriangles + MAX_RENDER_TRIANGLES - 1) / MAX_RENDER_TRIANGLES)
        val triangles = ArrayList<GlbTriangle>(minOf(totalTriangles, MAX_RENDER_TRIANGLES))
        var t = 0
        while (t < totalTriangles) {
            val i0 = allIndices[t * 3]
            val i1 = allIndices[t * 3 + 1]
            val i2 = allIndices[t * 3 + 2]
            if (i0 in 0 until totalVertices && i1 in 0 until totalVertices && i2 in 0 until totalVertices) {
                val ax = normPos[i1 * 3] - normPos[i0 * 3]
                val ay = normPos[i1 * 3 + 1] - normPos[i0 * 3 + 1]
                val az = normPos[i1 * 3 + 2] - normPos[i0 * 3 + 2]
                val bx = normPos[i2 * 3] - normPos[i0 * 3]
                val by = normPos[i2 * 3 + 1] - normPos[i0 * 3 + 1]
                val bz = normPos[i2 * 3 + 2] - normPos[i0 * 3 + 2]

                var nx = ay * bz - az * by
                var ny = az * bx - ax * bz
                var nz = ax * by - ay * bx
                val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                nx /= len
                ny /= len
                nz /= len

                triangles.add(GlbTriangle(i0, i1, i2, nx, ny, nz))
            }
            t += triStep
        }

        if (triangles.isEmpty()) {
            return GlbLoadResult.Failure("No valid triangles inside .glb.")
        }

        val label = parsedMeshName ?: defaultName
        return GlbLoadResult.Success(
            GlbModelMesh(
                modelName = label,
                positionsXyz = normPos,
                triangles = triangles,
                sourceVertexCount = totalVertices,
                sourceTriangleCount = totalTriangles,
                byteSize = bytes.size,
            ),
        )
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
}
