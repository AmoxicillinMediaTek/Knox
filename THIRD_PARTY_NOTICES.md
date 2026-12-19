# Third-party notices

This file lists the third-party components that ship inside the Knox APK or
that Knox contacts at runtime. Versions are pinned in
`gradle/libs.versions.toml`, in the build files or in the workflow. The
license column was checked against the project's own POM `<licenses>` entry or
against the LICENSE file of the project itself.

## Libraries and assets in the APK

| Component | Version | License | Source |
|---|---|---|---|
| Kotlin standard library | 2.4.21 | Apache-2.0 | https://github.com/JetBrains/kotlin |
| Jetpack Compose (BOM: ui, ui-graphics, foundation, material-icons-extended) | 2026.12.00 | Apache-2.0 | https://developer.android.com/jetpack/compose |
| AndroidX Core | 1.19.1 | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| AndroidX Activity | 1.13.0 | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| AndroidX Lifecycle | 2.11.1 | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| AndroidX Navigation | 2.10.2 | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| AndroidX Room | 2.8.5 | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| AndroidX WorkManager | 2.11.2 | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| AndroidX DataStore | 1.3.0 | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| OkHttp | 5.5.1 | Apache-2.0 | https://square.github.io/okhttp/ |
| kotlinx.serialization (json) | 1.13.0 | Apache-2.0 | https://github.com/Kotlin/kotlinx.serialization |
| kotlinx.coroutines (android) | 1.11.0 | Apache-2.0 | https://github.com/Kotlin/kotlinx.coroutines |
| Apache Commons Compress | 1.28.0 | Apache-2.0 | https://commons.apache.org/proper/commons-compress/ |
| jsoup | 1.24.1 | MIT | https://jsoup.org/ |
| Eclipse JGit (`org.eclipse.jgit:org.eclipse.jgit`) | 5.13.5.202508271544-r | Eclipse Distribution License 1.0 | https://www.eclipse.org/jgit/ |
| JavaEWAH (`com.googlecode.javaewah:JavaEWAH`, a JGit dependency) | 1.1.13 | Apache-2.0 | https://github.com/JetBrains/intellij-community |
| slf4j-api and slf4j-nop (`org.slf4j`) | 1.7.30 and 1.7.36 | MIT | https://www.slf4j.org/ |
| Sora Editor (`io.github.Rosemoe.sora-editor`, modules `editor` and `language-textmate`) | 0.23.6 | LGPL-2.1 | https://github.com/Rosemoe/sora-editor |
| TextMate grammars (bundled assets, derived from the VS Code grammars) | as shipped in the sora-editor demo assets | MIT | https://github.com/martinring/tmlanguage |
| TextMate themes `darcula`, `quietlight`, `abyss`, `solarized_dark` (bundled assets) | as shipped in the sora-editor demo assets | see project page | https://github.com/Rosemoe/sora-editor |

The Sora Editor license text is bundled with the app at
`app/src/main/assets/textmate/LICENSE-sora-editor.txt`.

## Native binaries in the APK

| Component | Version | License | Source |
|---|---|---|---|
| PRoot and the PRoot loader (`libproot.so`, `libproot-loader.so` for arm64-v8a, armeabi-v7a and x86_64) | built from PRoot by the `green-green-avk/build-proot-android` build scripts, commit `01f83b8` (2023-06-23) | GPL-2.0 for the PRoot binary, MIT for the build scripts | https://github.com/termux/proot and https://github.com/green-green-avk/build-proot-android |
| llama.cpp `llama-server` (`libllama-server.so`, `libllama-server-dotprod.so`, arm64-v8a) | `v1.1.1` | MIT | https://github.com/ggml-org/llama.cpp |

PRoot is executed as a separate program: it is not linked into the app, it
runs as a child process inside the PRoot sandbox.

## Contacted at runtime, not shipped

| Component | Version | License | Source |
|---|---|---|---|
| Alpine Linux minirootfs and its package repositories (downloaded on request from `dl-cdn.alpinelinux.org`, verified by SHA-256) | `v3.22` by default | see project page | https://alpinelinux.org/ |
| DuckDuckGo (the `web_search` tool queries the HTML and Lite result pages and the Instant Answer API) | service, queried over HTTPS | service, no code is bundled | https://duckduckgo.com/ |

## Notes

- "see project page" means the license could not be confirmed from a LICENSE
  file in the project itself; the linked project page states the terms.
- The versions above are the ones pinned by Knox. A release APK may contain
  additional transitive dependencies with the same licenses.
