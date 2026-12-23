<p align="center">
  <img src="docs/icon.png" width="128" alt="Knox app icon">
</p>

<h1 align="center">Knox</h1>

<p align="center">An AI chat client for Android that runs models on the device, gives the model a sandboxed Linux shell, and ships a code editor with Git.</p>

<p align="center">
  <a href="https://github.com/AmoxicillinMediaTek/Knox/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/AmoxicillinMediaTek/Knox?style=flat"></a>
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/license-MIT-blue?style=flat"></a>
  <a href="https://github.com/AmoxicillinMediaTek/Knox/actions/workflows/android.yml"><img alt="Build status" src="https://github.com/AmoxicillinMediaTek/Knox/actions/workflows/android.yml/badge.svg"></a>
  <img alt="Android 8.0 or newer" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat">
  <img alt="Kotlin 2.4" src="https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=flat">
  <img alt="Jetpack Compose" src="https://img.shields.io/badge/Jetpack%20Compose-2026.12.00-4285F4?style=flat">
</p>

<p align="center">
  <a href="#download-and-install">Download</a> &middot;
  <a href="#features">Features</a> &middot;
  <a href="#building-from-source">Building</a> &middot;
  <a href="#license">License</a>
</p>

## Summary

Knox is a native Android chat client for OpenAI-compatible endpoints, with
on-device models, agent tools that run inside a sandboxed Alpine Linux, and a
built-in code editor with Git. Everything is stored on the phone, and the app
ships no analytics and no telemetry.

## Description

Knox talks to any endpoint that speaks the OpenAI chat completions API: give
it a base URL and an API key, load the model list, pick a model and start
chatting. Answers stream in and are rendered as Markdown. Models that can also
run on the phone are supported too, through a bundled llama.cpp engine, so a
conversation does not need a server at all.

The app is not only a chat window. Each conversation gets its own workspace
folder, and the model can work inside it: run shell commands in a sandboxed
Alpine Linux, read and write files, edit them with a diff, search the web and
fetch pages. A full-screen code editor with a file explorer, a Git tab and run
configurations is built into the app, so the same workspace can be inspected and
changed while the model works on it.

Knox is meant for people who want a self-hosted assistant, an on-device model
or a phone-sized development environment. It is an independent project and is
not affiliated with, endorsed by or connected to any AI provider. The
providers, models and tools it uses are chosen by the person running it.

## Features

- **Chat** with streaming answers, Markdown rendering (headings, lists, tables,
  inline code and fenced code blocks with a copy button) and an auto-scroll
  that stops when you scroll up.
- **Reasoning** is shown in a collapsible accordion; reasoning fields and
  `<think>` blocks are parsed by one splitter and never end up in the answer.
- **Providers**: any OpenAI-compatible endpoint, models loaded from
  `{baseUrl}/models`, models grouped by provider, and a pinned "Use model id"
  block for models that are not in the loaded list.
- **On-device models**: GGUF files from a link or a file, served by a bundled
  llama.cpp engine that runs entirely on the phone.
- **Agent tools**: `bash` inside Alpine Linux, `read`, `write` and `edit` with
  diffs, `present_files`, `web_search`, `web_fetch` and `load_skill`.
- **Per-chat workspaces**: every conversation owns a folder that the tools
  mount as `/workspace`, so chats cannot see each other's files.
- **Context meter** with automatic compaction when the window fills up.
- **Message actions**: copy, select, edit a message, regenerate an answer,
  retry a failed turn and share. A finished answer is selected with a long
  press and the system toolbar.
- **Chat titles**: the model names a new chat after the first message.
- **IDE**: file explorer, tabbed editor with syntax highlighting and gutter
  diagnostics, a Git tab, run configurations and find in files.
- **Skills**: instruction files the model can load, added from a public GitHub
  repository and reviewed before they are installed.
- **Themes**: light and dark, plus a system setting and a font scale.

## Download and install

- Get the latest build from
  [the releases page](https://github.com/AmoxicillinMediaTek/Knox/releases/latest).
- Copy the APK to the phone and open it. Allow installs from that source when
  Android asks.
- Every release is signed with the same key, so it installs over the previous
  version and keeps your chats, settings and models.
- Each release lists the SHA-256 of the APK; compare it with the
  `.sha256` file if you want to check the download.
- Requirements: Android 8.0 (API 26) or newer. Local models need an arm64
  phone.

Early test builds were signed with a temporary key. If Android reports a
conflict with an older install, export your chats in **Settings > Data
controls > Export chats to JSON**, uninstall the old app and install the new
one again, then import the file.

## Privacy and security

- **API keys** are encrypted with an AES-256-GCM key held in the Android
  Keystore before they are written to the database.
- **Chats stay on the device.** They are stored in the app's private storage
  and are only exported when you export them yourself.
- **Requests go straight to the provider you configured.** Knox talks to that
  endpoint and to nothing else, except for the tools you let the model use.
- **Chat titles** are written by the model: the first message of every new chat
  is sent once more, in a separate request, to the model you selected.
- **Web search** sends the query text to DuckDuckGo. **Web fetch** requests the
  URL the model chose from the phone, so the site sees your IP address and a
  generic browser User-Agent. Local and private network addresses are blocked.
- **Local models** run on the phone; neither the prompt nor the answer leaves
  it.
- **The sandbox** mounts only the chat's own workspace as `/workspace` inside
  Alpine. The `cd` guard that keeps commands inside it is best effort; the
  hard guarantee is that nothing else is mounted.
- **Skills** are fetched straight from the public GitHub repository you type
  in, and only the text of a loaded skill is sent to the model.
- **No analytics, no telemetry.** The app contains no analytics or crash
  reporting SDK and sends no usage data anywhere. The crash screen is local.

## Building from source

You need JDK 17 and an Android SDK. The build is a normal Gradle build:

```
./gradlew assembleRelease
```

The release APK lands in `app/build/outputs/apk/release/`. Without a signing
keystore the release is signed with the local debug key, so it is still
installable.

CI does more: it builds the llama.cpp engine for `arm64-v8a` from source,
signs the APK with the project's permanent key and publishes the result as a
GitHub release. The llama.cpp binaries are not in the repository, so a local
build has no engine and the local models page says so.

### Signing key

Create a keystore and keep it safe; the same key must be used for every
release:

```
keytool -genkeypair -v -keystore knox.jks -keyalg RSA -keysize 4096 \
  -validity 10000 -alias knox -storepass <store-password> \
  -keypass <key-password> -dname "CN=Knox"
base64 -w0 knox.jks > knox.jks.b64
```

The repository holds four secrets and one variable:

| Name | Kind | Value |
|---|---|---|
| `KNOX_KEYSTORE_BASE64` | secret | the base64 of the keystore file |
| `KNOX_KEYSTORE_PASSWORD` | secret | the keystore password |
| `KNOX_KEY_ALIAS` | secret | the key alias |
| `KNOX_KEY_PASSWORD` | secret | the key password |
| `KNOX_CERT_SHA256` | variable | the certificate fingerprint, e.g. `97:1E:...:E5:00` |

The fingerprint is read with `keytool -list -v -keystore knox.jks`. The
workflow compares it with the certificate of the built APK and fails when it
does not match. A pull request from a fork has no access to the secrets, so it
builds a debug-signed APK and skips the comparison.

## Linux (Alpine)

Knox installs **Alpine v3.22** by default. It is the newest release that
ships apk-tools 2; v3.23 and later ship apk-tools 3, whose index handling
PRoot rejects. **Settings > Linux (Alpine)** has an **Alpine release** row
with a v3.22 and a latest-stable picker, and for a release with apk-tools 3 it
can install `apk-tools-static` 2.14.13 as `/usr/local/bin/apk`.

The minirootfs is downloaded on demand from `dl-cdn.alpinelinux.org`, verified
by SHA-256 and extracted with Apache Commons Compress. Commands run through
PRoot, which needs no root.

## Local models

**Settings > Providers > Local models** holds GGUF models that run on the
device:

- GGUF only, single-file models. Split shards and `mmproj` vision projectors
  are not supported.
- `arm64-v8a` only, with the bundled llama.cpp engine.
- Files are copied into private app storage; nothing is sent to a server.
- Loading a model needs enough free RAM for the weights plus the KV cache, and
  the phone needs enough free storage to download or copy the file.

The third-party and local sources can be turned off independently on the
Providers page. Models that are detected as not instruction-tuned get tools
turned off automatically; this can be overridden per model in Model Settings.

## Web search and web fetch

`web_search` needs no API key and no Alpine install. Queries go to DuckDuckGo
(the HTML result pages and its Instant Answer API); nothing else from the chat
or the app is sent. The app keeps a short-lived in-memory cache of the last few
queries and sends at most one search at a time.

`web_fetch` requests the URL the model chose directly from the phone. No
cookies are stored, and local and private network addresses are blocked.

## IDE

The folder button next to **New chat** opens a mobile IDE in a full-screen
page, with an explorer drawer, an editor with tabs and a status bar, a Git tab,
run configurations with a read-only output panel and a project switcher.

- **Projects**: every chat has its own workspace under
  `filesDir/workspaces/<dir>`. Standalone projects live under
  `filesDir/projects/<dir>`. A chat can be bound to a standalone project and
  then uses that folder as `/workspace` for the tools. Deleting a chat or
  "Delete all workspaces" never deletes a standalone project folder.
- **Editor**: one shared sora-editor view with TextMate syntax highlighting,
  line numbers, current-line highlight, indent guides, bracket matching,
  auto-close/auto-indent, pinch zoom and optional keyword completion. Tabs
  keep their own undo stack and cursor. The viewer and the editor share one
  atomic saver: UTF-8, CRLF and BOM are kept, the file is written to a
  temporary file and renamed over the target, and a file that changed on disk
  is reported instead of overwritten.
- **Diagnostics** are cheap built-in checks, not a language server: JSON, XML,
  YAML indentation, merge-conflict markers and conservative bracket balancing
  run after a short pause, and the output of a run is parsed for
  `path:line:col` problems and Python tracebacks. Problems show up as
  left-gutter markers and wavy underlines, and in a Problems sheet grouped by
  file.
- **Runs** need Alpine Linux. Commands run through the PRoot launcher with the
  project root mounted at `/workspace`. The output panel is read-only (stdout
  and stderr only); there is no terminal, no stdin and no interactive shell.
  A run continues while the IDE page is left, as long as the app process
  lives.
- **Git** uses JGit. Only HTTPS remotes with access tokens are supported; SSH
  (`ssh://` and `git@`) is rejected. There are no submodules, no Git LFS and no
  hooks. Tokens are encrypted with the Android Keystore, are never written to
  a remote URL or a Git config, are never logged, and are only used for the
  host they were saved for. Status refresh has a 15 s limit, commit history is
  paged, and diffs reuse the same diff view as the chat.
- **Find in files** walks the project off the main thread, skips `.git`, build
  folders and binary or large files, and stops at 500 matches.

## Skills

A skill is a folder with a `SKILL.md` file: a name, a description and
instructions the model follows for a certain kind of task. Knox ships one
built-in skill (`knox`) that explains the tools, the workspace and the rules of
the app; it is loaded automatically before the first tool call.

- Add skills in **Settings > Providers > Skills**. Type a public GitHub
  repository as `owner/repo` (the same format as `npx skills add owner/repo`);
  a GitHub link works too.
- Knox downloads the repository directly from `github.com`, finds every folder
  with a `SKILL.md` and shows them in a review sheet with their name,
  description, size and a preview of the file. Nothing is installed before you
  press **Add**.
- Installed skills can be viewed, updated, disabled or removed. A disabled
  skill is never offered to the model.
- The model loads a skill with the `load_skill` tool. The text of the loaded
  skill is sent to the model, and the files of the skill are copied into the
  workspace of the chat.
- A skill is instructions, not code the app runs by itself. Some skills ship
  scripts that the model may run in the sandbox, so only add skills from
  sources you trust.

## Third-party binaries

Prebuilt PRoot binaries and the PRoot loader are bundled as Android native
libraries so commands can run inside Alpine without root:

- Source: `https://github.com/green-green-avk/build-proot-android` (build
  scripts and prebuilt packages), commit `01f83b8` (2023-06-23); files
  `packages/proot-android-{aarch64,armv7a,x86_64}.tar.gz`.
- ABIs: `arm64-v8a` (aarch64), `armeabi-v7a` (armv7a), `x86_64`.
- Committed as `app/src/main/jniLibs/<abi>/libproot.so` and
  `app/src/main/jniLibs/<abi>/libproot-loader.so`.
- The `proot` binary links only against `libdl.so` and `libc.so`; the loader is
  static. The PRoot binary is licensed under **GPL-2.0**; the upstream build
  scripts are MIT. PRoot runs as a separate program.
- Source tarball SHA-256:
  - `proot-android-aarch64.tar.gz`: `9629eb30cdf86e95c6ba681f8ab89c6fdaa9eca093d5577163513c99af5ca281`
  - `proot-android-armv7a.tar.gz`: `3b91c7200adf60c5a61707cf1c7540f3fd16cc97357bb17fea3f4b38819142cb`
  - `proot-android-x86_64.tar.gz`: `f7ecbd4ee1041eefc2d843aa9c080a583fd6c3bb010b3bb7b7522ba05e06bf95`

On-device models run on **llama.cpp** (`ggml-org/llama.cpp`, MIT). The
`llama-server` binary is built from source in GitHub Actions for `arm64-v8a`,
pinned to tag `v1.1.1`, and shipped as `libllama-server.so` in the APK. A
second build with ARM dot-product instructions is used when the phone reports
them, with a fallback to the baseline build. The generated binaries and the
version asset are git-ignored and produced only by CI.

At runtime Knox starts `llama-server` as a child process on `127.0.0.1` with a
random per-session API key and talks to it over its OpenAI-compatible API. The
model file stays in the app's private storage and no prompt or response leaves
the phone.

The full list of components, with versions and licenses, is in
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## License

Knox is released under the MIT License. See [LICENSE](LICENSE). Third-party
components keep their own licenses, see
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
