# Third party work

Still Music is under the [Mozilla Public License 2.0](LICENSE). These parts are not:

| What | Where | License |
| --- | --- | --- |
| Inter | `app/vendor/still/fonts/`, `android/*/src/main/res/font/` | [SIL OFL 1.1](LICENSES/Inter-OFL.txt) |
| Alegreya Sans, Atkinson Hyperlegible Next, Barlow, Jost, Literata, Martian Mono, National Park | Inside the looks: `app/vendor/still/packs/themes/`, `android/still-kit/src/main/assets/still-themes/` | SIL OFL 1.1, the text and what was changed are in each look's `fonts/licence.json` |
| Tabler Icons | Some icons in both apps | [MIT](LICENSES/Tabler-MIT.txt) |
| Gradle wrapper | `android/gradlew`, `android/gradle/wrapper/` | Apache 2.0 |

Packages the apps are built with, fetched at build time and part of the downloads:

| What | License |
| --- | --- |
| Electron, electron-updater | MIT |
| Transformers.js | Apache 2.0 |
| ONNX Runtime | MIT |
| AndroidX, Jetpack Compose, Media3, Kotlin | Apache 2.0 |

The exact versions are in `desktop/package-lock.json` and `android/app/build.gradle.kts`.

Not part of the downloads: ffmpeg, which you install yourself, and the listening models ([EmbeddingGemma 2](https://huggingface.co/onnx-community/embeddinggemma-2-ONNX) and [CLAP](https://huggingface.co/Xenova/larger_clap_music_and_speech), both Apache 2.0).
