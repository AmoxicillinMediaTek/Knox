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
- **Mobile IDE**: the folder button next to **New chat** opens a full-screen
  IDE with a file explorer, tabbed sora-editor with syntax highlighting and
  gutter diagnostics, a Git tab (JGit over HTTPS with access tokens), run
  configurations on Alpine with a read-only output panel, find in files and a
  project switcher. No terminal, no SSH.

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

### Updating

CI signs every build with the project's permanent signing key (stored in the
repository secrets), so new APKs install over the previous app and keep your
chats, settings and models.

- **First permanent-key build:** if you already have an older Knox build that was
  signed with a different (temporary debug) key, Android refuses to install over
  it. Uninstall the old app once, then install this build.
- **Save your chats first:** before uninstalling, open **Settings > Data
  controls > Export chats to JSON** and keep the file. After installing, import
  it with **Settings > Data controls > Import chats from JSON**.
- **Later builds:** install normally; they update in place and keep all data.
  There is no need to uninstall again.
- **Never lose the signing key.** Without the same key, future builds cannot
  install over an existing install. The keystore is provided to CI through the
  `KNOX_KEYSTORE_BASE64`, `KNOX_KEYSTORE_PASSWORD`, `KNOX_KEY_ALIAS` and
  `KNOX_KEY_PASSWORD` secrets, and `KNOX_CERT_SHA256` pins the certificate so a
  build signed with the wrong key fails the workflow. Keep a private backup of
  the keystore and its credentials.

## Agent tools and Alpine Linux

Each chat gets its own workspace folder (`filesDir/workspaces/<title>-<chatId>`).
The model can call `bash`, `read`, `write`, `edit`, `present_files`,
`web_search` and `web_fetch`; only the chat's workspace is bind-mounted at
`/workspace` inside Alpine, so other chats, the database and API keys are
unreachable. The `cd` guard is best effort; the hard guarantee is that nothing
but the chat workspace is mounted.

### Web search

`web_search` needs no API key and no Alpine install. Queries are sent to
DuckDuckGo (the HTML result pages and its Instant Answer API); nothing else from
the chat or the app is sent. The app keeps a short-lived in-memory cache of the
last few queries and sends at most one search at a time.

### Web fetch

`web_fetch` requests the URL the AI chooses directly from the phone, so the site
sees your IP address and a generic browser User-Agent. Nothing else from the
chat or the app is sent, no cookies are stored, and local and private network
addresses are blocked.

Alpine (minirootfs) is downloaded on demand from `dl-cdn.alpinelinux.org`,
verified by SHA-256 and extracted with Apache Commons Compress. Commands run
through PRoot, which needs no root.

### Linux (Alpine)

Knox installs **Alpine v3.22** by default. It is the newest release that ships
apk-tools 2 (2.14.13); v3.23 was the first release with apk-tools 3 (3.0.11),
and v3.24, v3.25 and `latest-stable` (currently 3.25.0) ship apk-tools 3 too.

apk-tools 3 publishes a downloaded index through an unnamed `O_TMPFILE` and
links it into the cache with `linkat("/proc/self/fd/N", ...)` (`src/io.c`,
`fdo_close`). PRoot rejects that link with `EPERM`, so `apk update` fails with
"Operation not permitted" even when busybox `wget` and the file-operation probe
(touch, chmod, chown, ln, mv, rm) work. apk-tools 2 writes a temporary file and
renames it, which PRoot supports.

Settings > Linux (Alpine) therefore defaults to v3.22 and has an **Alpine
release** row with a v3.22 / latest-stable picker. For a release that ships
apk-tools 3, the self-test can install `apk-tools-static` 2.14.13 as
`/usr/local/bin/apk` (the "apk-2 shim"); it is removed again if the test fails.

Verified with curl: the v3.22 `latest-releases.yaml` for aarch64, armv7 and
x86_64 lists an `alpine-minirootfs` file with a `sha256`, and
`apk-tools-static-2.14.13-r0.apk` exists in `v3.22/main` for all three arches.
Alpine v3.22, v3.23 and v3.25 still serve a v2 `APKINDEX.tar.gz` and v2 `.apk`
packages, so the shim can use either release's repositories.

## Third-party binaries

Prebuilt PRoot binaries and the PRoot loader are bundled as Android native
libraries so commands can run inside Alpine without root:

- Source: `https://github.com/green-green-avk/build-proot-android` (build scripts
  and prebuilt packages), commit `01f83b8` (2023-06-23); files
  `packages/proot-android-{aarch64,armv7a,x86_64}.tar.gz`.
- ABIs: `arm64-v8a` (aarch64), `armeabi-v7a` (armv7a), `x86_64`.
- Committed as `app/src/main/jniLibs/<abi>/libproot.so` and
  `app/src/main/jniLibs/<abi>/libproot-loader.so`.
- The `proot` binary links only against `libdl.so` and `libc.so`; the loader is
  static. The PRoot binary is licensed under **GPL-2.0** (the upstream build
  scripts are MIT).
- Source tarball SHA-256:
  - `proot-android-aarch64.tar.gz`: `9629eb30cdf86e95c6ba681f8ab89c6fdaa9eca093d5577163513c99af5ca281`
  - `proot-android-armv7a.tar.gz`: `3b91c7200adf60c5a61707cf1c7540f3fd16cc97357bb17fea3f4b38819142cb`
  - `proot-android-x86_64.tar.gz`: `f7ecbd4ee1041eefc2d843aa9c080a583fd6c3bb010b3bb7b7522ba05e06bf95`

### sora-editor and TextMate assets

The full-screen file viewer uses **sora-editor** `0.23.6`
(`io.github.Rosemoe.sora-editor`, modules `editor` and `language-textmate`),
licensed under **LGPL-2.1**. Its license text is bundled at
`app/src/main/assets/textmate/LICENSE-sora-editor.txt`. The TextMate grammars
and the dark/light themes in that folder come from the sora-editor demo assets
and remain under their respective upstream licenses:

- Grammars (derived from the VS Code grammars, MIT): `kotlin`, `java`,
  `python`, `javascript`, `html`, `xml`, `markdown`, `lua`.
- Themes: `darcula`, `quietlight`, `abyss`, `solarized_dark` (as shipped in the
  sora-editor demo assets).

Grammars and themes that were not present in those demo assets are not bundled;
unknown files open as plain text. The viewer uses no Material Components or
Material 3 widgets.

### llama.cpp

On-device models run on **llama.cpp** (`ggml-org/llama.cpp`, MIT). The
`llama-server` binary is built from source in GitHub Actions for `arm64-v8a`,
pinned to tag `v1.1.1`, and shipped as `libllama-server.so` in the APK. A second
build with ARM dot-product instructions is used when the phone reports them,
with a fallback to the baseline build. The generated binaries and the version
asset are git-ignored and produced only by CI.

At runtime Knox starts `llama-server` as a child process on `127.0.0.1` with a
random per-session API key and talks to it over its OpenAI-compatible API. The
model file stays in the app's private storage and no prompt or response leaves
the phone.

## IDE

The folder button next to **New chat** opens a mobile IDE in a full-screen
Compose page. It has an explorer drawer (opened over the editor), an editor
with tabs and a status bar, a Git tab, run configurations with a read-only
output panel, and a project switcher.

- **Projects**: every chat has its own workspace under
  `filesDir/workspaces/<dir>`. Standalone projects live under
  `filesDir/projects/<dir>`. A chat can be bound to a standalone project; it
  then uses that folder as `/workspace` for the AI tools. Deleting a chat or
  "Delete all workspaces" never deletes a standalone project folder.
- **Editor**: one shared sora-editor view (`KnoxCodeEditor`) with TextMate
  syntax highlighting, line numbers, current-line highlight, indent guides,
  bracket matching, auto-close/auto-indent, pinch zoom and optional keyword
  completion. Tabs keep their own `Content` object (text, undo stack and
  cursor). The viewer's atomic saver is shared: UTF-8, CRLF/BOM kept, temp file
  plus rename, and a changed-on-disk check.
- **Diagnostics**: cheap built-in checks, not a language server. JSON, XML,
  YAML indentation, merge-conflict markers and conservative bracket balancing
  run after a 600 ms pause; run output is also parsed for `path:line:col`
  problems and Python tracebacks. Problems appear as left-gutter markers and
  wavy underlines, with a Problems sheet grouped by file.
- **Runs** need Alpine Linux (Settings > Linux (Alpine)). Commands run through
  the existing PRoot launcher with the project root mounted at `/workspace`.
  The output panel is read-only (stdout/stderr only); there is no terminal,
  stdin or interactive shell. Runs continue in the application scope while the
  IDE page is left, as long as the app process lives.
- **Git** uses JGit. Only HTTPS remotes with access tokens are supported; SSH
  (`ssh://`/`git@`) is rejected. There are no submodules, Git LFS or hooks.
  Tokens are encrypted with the Android Keystore, never written to a remote URL
  or Git config, never logged, and only used for the host they were saved for.
  Status refresh has a 15 s limit, commit history is paged, and diffs reuse the
  existing `LineDiff`/`DiffView`. JGit 5.13 does not expose a shallow-clone
  depth option; the clone sheet's "Shallow clone" switch is shown but the
  pinned JGit version performs a normal clone.
- **Find in files** walks the project off the main thread, skipping `.git`,
  build folders and binary/large files, and caps results at 500.
- **Data**: the Room schema gained `projects`, `run_configs` and a nullable
  `chats.projectId` through an additive migration. DataStore holds the last
  project, session tabs, selected run, IDE settings and the Git identity. The
  existing `editorFontSize`/`editorWordWrap` keys are shared with the viewer.

### IDE third-party items

- **JGit** `5.13.5.202508271544-r` (`org.eclipse.jgit:org.eclipse.jgit`),
  Eclipse Distribution License 1.0 (EDL-1.0), Java 8 build.
- **slf4j-nop** `1.7.36` (`org.slf4j:slf4j-nop`), MIT, used to silence JGit
  logging.
- sora-editor and the TextMate assets are listed above.

## Local models

Settings > Providers > Local models holds GGUF models that run on the device:

- GGUF only, single-file models. Split shards and `mmproj` vision projectors are
  not supported.
- `arm64-v8a` only, with the bundled llama.cpp engine.
- Files are copied into private app storage; nothing is sent to a server.
- Loading a model needs enough free RAM for the weights plus the KV cache, and
  the phone needs enough free storage to download or copy the file.

The third-party and local sources can be turned off independently on the
Providers page. Turning a source off hides its models from the model picker and
the model settings sheet, and stops the local server.

Models detected as not instruction-tuned get tools turned off automatically;
this can be overridden per model in Model Settings > Model Options.
