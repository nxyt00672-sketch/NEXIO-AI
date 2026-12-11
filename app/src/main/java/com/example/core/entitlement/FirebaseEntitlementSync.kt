package com.example.core.entitlement

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.Date
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class OperationType {
    CREATE,
    UPDATE,
    DELETE,
    GET,
    LIST,
    WRITE,
}

internal fun handleFirestoreError(
    exception: Exception,
    operationType: OperationType,
    path: String?,
    currentUid: String? = null,
) {
    val auth = runCatching { FirebaseAuth.getInstance() }.getOrNull()
    val user = auth?.currentUser
    val payload = JSONObject().apply {
        put("error", exception.message ?: exception::class.java.simpleName)
        put("operationType", operationType.name.lowercase())
        put("path", path ?: JSONObject.NULL)
        put(
            "authInfo",
            JSONObject().apply {
                put("userId", user?.uid ?: currentUid ?: JSONObject.NULL)
                put("email", user?.email ?: JSONObject.NULL)
                put("emailVerified", user?.isEmailVerified ?: false)
                put("isAnonymous", user?.isAnonymous ?: false)
            },
        )
    }
    Log.e("FirestoreError", payload.toString(), exception)
}

internal suspend fun <T> Task<T>.awaitTask(timeoutMs: Long = 15_000L): T = withTimeout(timeoutMs) {
    suspendCancellableCoroutine { cont ->
        addOnCompleteListener { task ->
            if (!cont.isActive) return@addOnCompleteListener
            if (task.isCanceled) {
                cont.cancel()
            } else {
                val err = task.exception
                if (err != null) {
                    cont.resumeWithException(err)
                } else {
                    cont.resume(task.result)
                }
            }
        }
    }
}

sealed interface ServerEntitlementSyncOutcome {
    data class ActivePro(
        val serverNowMillis: Long,
        val expiresAtMillis: Long,
        val deviceIds: List<String>,
        val lastCode: String?,
    ) : ServerEntitlementSyncOutcome

    data class ExpiredPro(
        val serverNowMillis: Long,
        val expiresAtMillis: Long,
    ) : ServerEntitlementSyncOutcome

    data class NoEntitlement(
        val serverNowMillis: Long,
    ) : ServerEntitlementSyncOutcome

    data class DeviceLimitReached(
        val serverNowMillis: Long,
        val expiresAtMillis: Long,
    ) : ServerEntitlementSyncOutcome

    data class Failure(
        val message: String,
    ) : ServerEntitlementSyncOutcome
}

sealed interface CodeRedeemOutcome {
    data class Success(
        val code: String,
        val durationDays: Int,
        val serverNowMillis: Long,
        val expiresAtMillis: Long,
        val deviceIds: List<String>,
    ) : CodeRedeemOutcome

    data class Failure(
        val message: String,
    ) : CodeRedeemOutcome
}

data class FirebaseUserIdentity(
    val uid: String,
    val email: String?,
    val displayName: String?,
)

class GoogleAuthManager(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val credentialManager = CredentialManager.create(appContext)
    private val webClientId: String = runCatching {
        appContext.getString(R.string.default_web_client_id)
    }.getOrDefault("")

    private val auth: FirebaseAuth? = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        }
        FirebaseAuth.getInstance()
    }.getOrNull()

    fun currentIdentity(): FirebaseUserIdentity? =
        auth?.currentUser?.toIdentity()

    fun authStateFlow(): Flow<FirebaseUserIdentity?> = callbackFlow {
        val firebaseAuth = auth
        if (firebaseAuth == null) {
            trySend(null)
            close()
            return@callbackFlow
        }
        val listener = FirebaseAuth.AuthStateListener { state ->
            trySend(state.currentUser?.toIdentity())
        }
        firebaseAuth.addAuthStateListener(listener)
        trySend(firebaseAuth.currentUser?.toIdentity())
        awaitClose {
            firebaseAuth.removeAuthStateListener(listener)
        }
    }

    suspend fun attemptAutoSignIn(activity: Activity): Result<FirebaseUserIdentity> {
        val firebaseAuth = auth ?: return Result.failure(IllegalStateException("Firebase Auth unavailable."))
        if (webClientId.isBlank()) {
            return Result.failure(IllegalStateException("Google Sign-In client ID is not configured."))
        }
        return try {
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(true)
                .setServerClientId(webClientId)
                .setAutoSelectEnabled(true)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()
            val response = credentialManager.getCredential(activity, request)
            handleCredentialResponse(firebaseAuth, response.credential)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun signInWithGoogle(activity: Activity): Result<FirebaseUserIdentity> {
        val firebaseAuth = auth ?: return Result.failure(IllegalStateException("Firebase Auth unavailable."))
        if (webClientId.isBlank()) {
            return Result.failure(IllegalStateException("Google Sign-In client ID is not configured."))
        }
        return try {
            val signInOption = GetSignInWithGoogleOption.Builder(webClientId).build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(signInOption)
                .build()
            val response = credentialManager.getCredential(activity, request)
            handleCredentialResponse(firebaseAuth, response.credential)
        } catch (e: CancellationException) {
            throw e
        } catch (_: GetCredentialCancellationException) {
            Result.failure(IllegalStateException("Google Sign-In was cancelled."))
        } catch (_: NoCredentialException) {
            Result.failure(IllegalStateException("No Google account found on this device."))
        } catch (e: GetCredentialException) {
            Result.failure(IllegalStateException(e.errorMessage?.toString() ?: "Google Sign-In failed."))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.message ?: "Google Sign-In failed."))
        }
    }

    private suspend fun handleCredentialResponse(
        firebaseAuth: FirebaseAuth,
        credential: androidx.credentials.Credential,
    ): Result<FirebaseUserIdentity> {
        if (credential !is CustomCredential ||
            credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            return Result.failure(IllegalStateException("Unsupported credential type returned."))
        }
        val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
        val firebaseCred = GoogleAuthProvider.getCredential(googleCred.idToken, null)
        val authResult = firebaseAuth.signInWithCredential(firebaseCred).awaitTask()
        val user = authResult.user
            ?: return Result.failure(IllegalStateException("Google Sign-In completed without a user profile."))
        return Result.success(user.toIdentity())
    }

    suspend fun signOut(beforeAuthSignOut: suspend () -> Unit = {}) {
        withContext(NonCancellable) {
            runCatching { beforeAuthSignOut() }
            runCatching {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            }
            runCatching {
                auth?.signOut()
            }
        }
    }

    private fun FirebaseUser.toIdentity(): FirebaseUserIdentity = FirebaseUserIdentity(
        uid = uid,
        email = email,
        displayName = displayName,
    )
}

class FirestoreEntitlementRepository(
    context: Context,
) {
    private val appContext = context.applicationContext

    private val db: FirebaseFirestore? by lazy {
        runCatching {
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                FirebaseApp.initializeApp(appContext)
            }
            val databaseId = appContext.getString(R.string.firestore_database_id)
            FirebaseFirestore.getInstance(databaseId)
        }.getOrNull()
    }

    /**
     * Streams ONLY the authenticated user's own `entitlements/{uid}` document.
     */
    fun observeOwnEntitlement(uid: String): Flow<DocumentSnapshot?> = callbackFlow {
        val firestore = db
        if (uid.isBlank() || firestore == null) {
            trySend(null)
            close()
            return@callbackFlow
        }
        val ref = firestore.collection(COLLECTION_ENTITLEMENTS).document(uid)
        val registration = ref.addSnapshotListener(MetadataChanges.EXCLUDE) { snapshot, error ->
            if (error != null) {
                if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    close()
                    return@addSnapshotListener
                }
                handleFirestoreError(
                    exception = error,
                    operationType = OperationType.GET,
                    path = "$COLLECTION_ENTITLEMENTS/$uid",
                    currentUid = uid,
                )
                return@addSnapshotListener
            }
            trySend(snapshot)
        }
        awaitClose {
            registration.remove()
        }
    }

    /**
     * Verifies `entitlements/{uid}` strictly against Firestore SERVER timestamp (`clock_probes/{uid}`),
     * never trusting the device clock, and registers this installation in `deviceIds` (max 2).
     */
    suspend fun syncWithServerTime(
        uid: String,
        deviceId: String,
    ): ServerEntitlementSyncOutcome {
        if (uid.isBlank()) {
            return ServerEntitlementSyncOutcome.Failure("Sign in with Google first.")
        }
        val firestore = db
            ?: return ServerEntitlementSyncOutcome.Failure("Cloud database unavailable.")

        val probePath = "$COLLECTION_CLOCK_PROBES/$uid"
        val entPath = "$COLLECTION_ENTITLEMENTS/$uid"
        return try {
            val serverNowMs = fetchServerNowMillis(firestore, uid)
            val entRef = firestore.collection(COLLECTION_ENTITLEMENTS).document(uid)
            val snap = entRef.get(Source.SERVER).awaitTask()
            if (!snap.exists()) {
                return ServerEntitlementSyncOutcome.NoEntitlement(serverNowMs)
            }

            val plan = snap.getString("plan").orEmpty()
            val expiresAtMs = snap.getTimestamp("expiresAt")?.toDate()?.time
                ?: return ServerEntitlementSyncOutcome.NoEntitlement(serverNowMs)

            if (plan != "pro" || expiresAtMs <= serverNowMs) {
                return ServerEntitlementSyncOutcome.ExpiredPro(
                    serverNowMillis = serverNowMs,
                    expiresAtMillis = expiresAtMs,
                )
            }

            val existingDevices = extractDeviceIds(snap)
            val updatedDevices = if (deviceId in existingDevices) {
                existingDevices
            } else if (existingDevices.size < MAX_DEVICES) {
                val candidate = (existingDevices + deviceId).take(MAX_DEVICES)
                entRef.update(
                    mapOf(
                        "deviceIds" to candidate,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                ).awaitTask()
                candidate
            } else {
                return ServerEntitlementSyncOutcome.DeviceLimitReached(
                    serverNowMillis = serverNowMs,
                    expiresAtMillis = expiresAtMs,
                )
            }

            ServerEntitlementSyncOutcome.ActivePro(
                serverNowMillis = serverNowMs,
                expiresAtMillis = expiresAtMs,
                deviceIds = updatedDevices,
                lastCode = snap.getString("lastCode"),
            )
        } catch (_: TimeoutCancellationException) {
            ServerEntitlementSyncOutcome.Failure("Server check timed out. Check internet and tap Retry.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val path = if ((e.message ?: "").contains("clock_probes")) probePath else entPath
            handleFirestoreError(e, OperationType.GET, path, uid)
            ServerEntitlementSyncOutcome.Failure(
                e.message ?: "Unable to verify Pro status with server right now.",
            )
        }
    }

    /**
     * Atomically redeems a single-use code in `codes/{code}` and creates/updates `entitlements/{uid}`
     * using server time (`clock_probes/{uid}`) for the expiration timestamp.
     */
    suspend fun redeemCode(
        uid: String,
        email: String,
        rawCode: String,
        deviceId: String,
    ): CodeRedeemOutcome {
        val codeId = rawCode.trim()
        if (!CODE_ID_REGEX.matches(codeId)) {
            return CodeRedeemOutcome.Failure("Invalid code format. Use letters, numbers, '-' or '_'.")
        }
        if (uid.isBlank()) {
            return CodeRedeemOutcome.Failure("Sign in with Google to redeem a code.")
        }
        val firestore = db
            ?: return CodeRedeemOutcome.Failure("Cloud database unavailable.")

        val safeEmail = email.ifBlank { "$uid@users.nexio.local" }
        val codePath = "$COLLECTION_CODES/$codeId"
        val entPath = "$COLLECTION_ENTITLEMENTS/$uid"

        return try {
            val serverNowMs = fetchServerNowMillis(firestore, uid)
            val codeRef = firestore.collection(COLLECTION_CODES).document(codeId)
            val entRef = firestore.collection(COLLECTION_ENTITLEMENTS).document(uid)

            val txResult = firestore.runTransaction { transaction ->
                val codeSnap = transaction.get(codeRef)
                if (!codeSnap.exists()) {
                    throw RedeemAbortException("Code not found. Check spelling and try again.")
                }
                val usedBy = codeSnap.getString("usedBy")
                if (!usedBy.isNullOrBlank()) {
                    throw RedeemAbortException("This code has already been used.")
                }
                val durationDays = (codeSnap.getLong("durationDays") ?: 30L).toInt().coerceIn(1, 365)

                val entSnap = transaction.get(entRef)
                val existingDevices = if (entSnap.exists()) extractDeviceIds(entSnap) else emptyList()
                val nextDevices = when {
                    deviceId in existingDevices -> existingDevices
                    existingDevices.size < MAX_DEVICES -> existingDevices + deviceId
                    else -> throw RedeemAbortException("Device limit reached (max 2 devices on this Pro account).")
                }

                val expiresAtMs = serverNowMs + durationDays * DAY_MILLIS
                val expiresTimestamp = Timestamp(Date(expiresAtMs))

                transaction.update(
                    codeRef,
                    mapOf(
                        "usedBy" to uid,
                        "usedAt" to FieldValue.serverTimestamp(),
                    ),
                )
                transaction.set(
                    entRef,
                    mapOf(
                        "email" to safeEmail,
                        "plan" to "pro",
                        "expiresAt" to expiresTimestamp,
                        "deviceIds" to nextDevices,
                        "lastCode" to codeId,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
                CodeRedeemOutcome.Success(
                    code = codeId,
                    durationDays = durationDays,
                    serverNowMillis = serverNowMs,
                    expiresAtMillis = expiresAtMs,
                    deviceIds = nextDevices,
                )
            }.awaitTask()

            txResult
        } catch (_: TimeoutCancellationException) {
            CodeRedeemOutcome.Failure("Code verification timed out. Check connection and try again.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: RedeemAbortException) {
            CodeRedeemOutcome.Failure(e.message ?: "Unable to redeem code.")
        } catch (e: FirebaseFirestoreException) {
            handleFirestoreError(e, OperationType.WRITE, "$codePath -> $entPath", uid)
            val friendly = when (e.code) {
                FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                    "Code could not be redeemed (invalid, expired, or already claimed)."
                FirebaseFirestoreException.Code.UNAVAILABLE ->
                    "Network unavailable. Connect to the internet to redeem a code."
                else -> e.message ?: "Unable to redeem code right now."
            }
            CodeRedeemOutcome.Failure(friendly)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, entPath, uid)
            CodeRedeemOutcome.Failure(e.message ?: "Unable to redeem code right now.")
        }
    }

    private suspend fun fetchServerNowMillis(
        firestore: FirebaseFirestore,
        uid: String,
    ): Long {
        val probeRef = firestore.collection(COLLECTION_CLOCK_PROBES).document(uid)
        probeRef.set(mapOf("serverNow" to FieldValue.serverTimestamp())).awaitTask()
        val probeSnap = probeRef.get(Source.SERVER).awaitTask()
        return probeSnap.getTimestamp("serverNow")?.toDate()?.time
            ?: throw IllegalStateException("Server timestamp unavailable.")
    }

    private fun extractDeviceIds(snapshot: DocumentSnapshot): List<String> =
        (snapshot.get("deviceIds") as? List<*>)
            ?.mapNotNull { it as? String }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            ?.take(MAX_DEVICES)
            .orEmpty()

    private class RedeemAbortException(message: String) : RuntimeException(message)

    companion object {
        const val COLLECTION_ENTITLEMENTS = "entitlements"
        const val COLLECTION_CODES = "codes"
        const val COLLECTION_CLOCK_PROBES = "clock_probes"
        const val MAX_DEVICES = 2
        private const val DAY_MILLIS = 86_400_000L
        private val CODE_ID_REGEX = Regex("^[a-zA-Z0-9_-]{1,64}$")
    }
}
