# NEXIO AI — Modular Development Plan & Performance Budget

## 1. Size, On-Device & Thermal/Performance Budget
- **App / On-Device Asset Budget**: Up to **~200–300 MB** reserved for on-device capabilities (voice verification, local models, 3D assets), while keeping the Compose UI lightweight, responsive, and easy on device RAM and battery.
- **Thermal & Battery Rules**:
  - Avoid heavy external server dependence for core phone interactions.
  - No idle background polling loops or unnecessary background compute that causes phone heating or lag.
  - Lazy-initialize audio/TTS engines only when Voice features are actively used.
  - Isolate each module inside a `SupervisorJob` + `ModuleErrorBoundary` so module faults never crash the core app or drop the API connection.

## 2. Strict Feature Rollout Order

### Phase 1 — API Key & Chat Stability (First Priority)
- **Modules**: `AndroidKeystoreApiKeyStore`, `GeminiApiClient`, `ConnectionManager`, `ChatModule`.
- **Goals**:
  - Reliable user-supplied Gemini API key saving, masking, testing, and clearing (zero hardcoded developer keys).
  - Smooth multilingual AI Chat (Hindi, English, Hinglish) with strict timeouts, exponential backoff retries, quota/rate-limit handling, and safe retry without dropping the connection.

### Phase 2 — Live Conversation (Second Priority)
- **Modules**: `VoiceModule` + `ConnectionManager.ensureConnectedOrRecover()`.
- **Goals**:
  - Enable live voice conversation only on top of verified Phase 1 API & chat stability.
  - Automatic transient connection recovery/reconnect handling so live sessions do not drop easily.

### Phase 3 — Owner Voice Recognition ("Om") & Sequential Modules (Third Priority)
- **3A. On-Device Owner Voice Recognition ("Om")**: `OwnerVoiceModule` slot for local speaker verification within the 200–300 MB budget without external server reliance.
- **3B. Screen Understanding & Phone Control**: `AutomationModule` with explicit Android system permission & user confirmation boundaries.
- **3C. 3D Character Viewport**: `CharacterModule` + `CharacterViewport` GLB/GLTF slot with expression, gesture, lip-sync, and docked modes.
- **3D. Multi-Step Agent Tasks & Ecosystem Modules**: `TaskAgentModule` (`Understand -> Plan -> Ask Permission -> Execute -> Verify -> Report`) and `EntitlementManager` gating (`Free` vs `Pro`, zero ads, no payment gateway).

## 3. Core Rules Retained
- App Name: **NEXIO AI** (Assistant: **NEXIO**)
- Dark Mode & Light Mode (`ThemeController` / `NexioTheme`)
- User-supplied Gemini API key via Android Keystore
- Zero ads and no payment gateway
- Strict proprietary `LICENSE` and GitHub Actions raw `.apk` release workflow (`.github/workflows/build-apk.yml`)
