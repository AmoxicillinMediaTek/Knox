# Knox

Knox is a native Android AI chat client built with Kotlin and Jetpack Compose.

It talks to any OpenAI-compatible endpoint (base URL + API key), streams replies
over SSE, renders Markdown, and keeps everything on device.

## Features

- **Chat** with streaming answers, auto-scroll that stops when you scroll up, and
  a Markdown renderer (headings, lists, tables, inline code and fenced code
  blocks with a language label and a copy button).
- **Thinking** is always on: the app sends `reasoning_effort: high` (retried once
  without it if a provider rejects the parameter). A single parser splits
  `reasoning_content` / `reasoning` deltas and `<think>...</think>` blocks into
  the reasoning accordion, and always removes the block from the answer. A hidden
  "think step by step" instruction is sent only for models that did not reason
  natively before. The accordion shimmers as "Thinking..." while the model
  thinks, then collapses automatically to "Thought for Ns" when the answer
  starts (a manual tap wins).
- **Per-message actions**: copy, select (a bottom sheet with a selectable copy),
  edit (user messages) and share.
- **Composer** with a model picker, file attachments (text files inlined into
  the prompt, images sent as base64 `image_url` parts), a send button that
  becomes a stop button while streaming, and `imePadding`. Enter always inserts
  a new line; messages are sent with the send button.
- **Model picker**: search, models grouped by provider, and a pinned
  "Use model id" block that sets an active model by hand even when it is not in
  a provider's loaded list. Hand-typed ids are stored as `custom` models
  (tagged, removable) and provider "Load models" never deletes them.
- **Sidebar** drawer: search across message text, chats grouped by Today /
  Yesterday / 7 Days / 30 Days / Month Year, multi-select bulk delete and
  long-press rename/delete.
- **Providers**: add a provider (name, base URL, API key), load models from
  `{baseUrl}/models` (with a `/model` fallback on 404), enable or disable
  models, and pick the active model.
- **Settings**: Providers, Data controls (export/import JSON, delete all chats,
  clear cached models), Language, Appearance (System/Light/Dark), Font size
  (0.85x-1.3x with live preview) and Personalization (system prompt,
  temperature, max tokens).

API keys are encrypted with an AES-256-GCM key held in the Android Keystore
before they are stored in Room.

## Architecture

- Single activity, MVVM: `ViewModel` + `StateFlow`, manual dependency injection
  through `AppContainer`.
- Room for chats, messages, providers and models (schema v2 adds a `isCustom`
  flag to models via an additive migration); DataStore for settings.
- OkHttp with manual SSE parsing; kotlinx.serialization for JSON.
- Navigation Compose for screens.
- A custom theme (colors, typography, shapes and font scale in
  `CompositionLocal`s) built from `androidx.compose.foundation` and `ui`
  primitives only. There is **no Material 3** dependency; switches, sliders,
  radios, buttons, dialogs, the drawer and the bottom sheets are custom.

Package: `com.knox.app` &middot; minSdk 26 &middot; targetSdk 37 &middot; compileSdk
37.1 (minor API level, required by Compose 1.13.1).

## Toolchain

Versions are pinned in `gradle/libs.versions.toml`:

| Component | Version |
|---|---|
| Android Gradle Plugin | 9.5.3 |
| Gradle | 9.9.3 |
| Kotlin | 2.4.21 |
| KSP | 2.3.15 |
| Compose BOM | 2026.12.00 |
| Room | 2.8.5 |

AGP 9 compiles Kotlin with its built-in support, so the
`org.jetbrains.kotlin.android` plugin is intentionally not applied. The Compose
and serialization Kotlin plugins are applied and pin the Kotlin version.

## Build

The project is built in CI; you do not need a local Android SDK.

- Push to `main` (or run the workflow manually) and the
  `.github/workflows/android.yml` workflow runs `./gradlew assembleDebug` on
  `ubuntu-latest` with JDK 17.

### Get the APK

- Open the repository's **Actions** tab, select the latest **Android CI** run and
  download the **Knox-debug-apk** artifact, or
- from a checkout: `gh run download --name Knox-debug-apk`.
