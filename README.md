# Amber

An interactive, edge-to-edge 3D Android experience where thousands of floating **"amber"** words drift through a deep twilight space and weave into a glowing golden-amber 34-petal botanical rose, thorny stem, and veined leaves.

## Highlights

- **Pure Floating-Word 3D Rose**: Zero solid petal meshes—every petal, stamen filament, sepal, thorn, and veined leaf is formed from suspended, camera-facing `"amber"` word sprites rendered with custom OpenGL ES 2.0 GLSL shaders.
- **30-Second Weaving Choreography**: Opens inside a quiet corridor of floating golden voices before swirling and weaving layer by layer into the full 5-whorl rose with a continuous gentle orbital camera reveal.
- **Natural Touch Controls**:
  - **Drag**: Smoothly orbit and tilt in 3D with natural rotational momentum.
  - **Pinch**: Zoom seamlessly from the full stem view right into a macro close-up of individual floating words on the glowing petals.
  - **Double-Tap**: Toggle effortlessly between close-up petal inspection and full-rose framing.
  - **Single Tap**: Send a radiant golden bloom pulse and burst of drifting sparkles through the petals.
  - **Corner Replay Button**: One discreet circular button in the top-right corner restarts the 30-second weaving animation at any time.
- **Optimized for Lower-End Devices**:
  - Single-channel `GL_ALPHA` word sprite atlases (14× smaller texture memory than RGBA).
  - Compact 36-byte / 32-byte packed GPU vertex buffers with early vertex culling and zero depth-buffer overhead.
  - Hardware-aware quality profiles (`LOW` / `MEDIUM` / `HIGH`) paired with a self-healing runtime frame-time watchdog that scales drawn word count smoothly via stratified index interleaving without clipping any part of the flower.
  - Zero per-frame heap allocations on the render thread and cached GL uniform/attribute handles.

## Tech Stack

- **Language**: Kotlin
- **UI Shell**: Jetpack Compose + Material 3 (edge-to-edge dark twilight theme)
- **3D Rendering**: OpenGL ES 2.0 (`GLSurfaceView`, custom GLSL ES 1.00 shaders, packed VBO/IBO chunks)
- **Testing**: JUnit 4 + Robolectric + Compose UI Test

## Project Structure

```text
app/src/main/java/com/example/
├── MainActivity.kt              # Edge-to-edge activity host
├── gl/
│   ├── AmberFlowerRenderer.kt   # OpenGL ES 2.0 renderer & adaptive FPS watchdog
│   ├── FlowerMeshBuilder.kt     # 34-petal 5-whorl rose, stem, leaf & hero voice VBO builder
│   ├── GlyphSculptAtlas.kt      # Single-channel GL_ALPHA "Amber" typographic sprite atlases
│   ├── QualityProfile.kt        # Hardware capability detection (LOW / MEDIUM / HIGH tiers)
│   └── ShaderProgram.kt         # GLSL ES 1.00 shaders with packed attributes & early culling
├── scene/
│   └── FlowerSceneState.kt      # 30s choreography timeline, camera orbit physics & sparkles
└── ui/
    ├── AmberFlowerScreen.kt     # Full-screen gesture canvas & corner replay button
    ├── FlowerViewModel.kt       # Configuration-safe scene state holder
    └── theme/                   # Twilight & warm golden-amber Material 3 theme
```

## Requirements

- **JDK**: 21 (Temurin recommended)
- **Android SDK**: `compileSdk 37`, `targetSdk 37`, `minSdk 24`
- **Gradle**: 9.3.1 (via wrapper)

## Building & Testing Locally

```bash
# Run unit and Robolectric tests
./gradlew :app:testDebugUnitTest

# Build a debug APK
./gradlew :app:assembleDebug

# Build a release APK (requires keystore env vars; see below)
./gradlew :app:assembleRelease
```

The built APKs are output to:
- Debug: `app/build/outputs/apk/debug/app-debug.apk`
- Release: `app/build/outputs/apk/release/app-release.apk`

## GitHub Release Workflow

The repository includes an automated GitHub Actions release workflow at `.github/workflows/release.yml`.

### Triggering a Release

1. **Tag push (automatic release)**:
   ```bash
   git tag v1.0.0
   git push origin v1.0.0
   ```
   GitHub Actions runs the unit tests, builds the release APK, generates a SHA-256 checksum, uploads the APK as a workflow artifact, and publishes a GitHub Release with `amber-v1.0.0.apk` attached.

2. **Manual run**: Open the **Actions** tab → **Release APK** → **Run workflow**. You can optionally specify a version tag and choose whether to publish a GitHub Release.

### Release Signing Secrets (Optional)

To sign releases consistently with your own upload keystore (recommended so users can install updates over previous versions), add the following repository secrets in **Settings → Secrets and variables → Actions**:

| Secret | Description |
| --- | --- |
| `KEYSTORE_BASE64` | Base64-encoded `.jks` keystore containing a key with alias `upload` |
| `STORE_PASSWORD` | Keystore password |
| `KEY_PASSWORD` | Key password for the `upload` alias |

Generate a keystore and base64 string locally:

```bash
keytool -genkeypair -v -keystore my-upload-key.jks -alias upload \
  -keyalg RSA -keysize 2048 -validity 10000
base64 -w 0 my-upload-key.jks
```

If these secrets are not yet configured, the workflow automatically generates a temporary signing key so the release APK still builds and installs cleanly for testing.
