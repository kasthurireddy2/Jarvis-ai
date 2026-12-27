# Third-party parts

This modified Jarvis app code is under the [GNU AGPL, version 3](LICENSE). These parts come from others.

| Part | Where | License |
|---|---|---|
| [Inter](https://github.com/rsms/inter), four weights, only the letters the screens need | in the app, `app/src/main/assets/fonts` | [SIL Open Font License 1.1](app/src/main/assets/fonts/OFL.txt) |
| Sound patterns of everyday Telugu speech, 20 sentences. They are numbers worked out from a recorded data set and can't be played back | in the app, `app/src/main/assets/everyday-speech.bin` | MIT, below |
| [speech_embedding](https://www.kaggle.com/models/google/speech-embedding) by Google, as packed by [openWakeWord](https://github.com/dscripka/openWakeWord). Its ready-made wake words are not used | downloaded when Wake by name is turned on | Apache 2.0 |
| AndroidX, Material Components, Kotlin and its coroutines, OkHttp and Okio | in the app | [Apache 2.0](third-party-licenses/Apache-2.0.txt) |
| [Public Suffix List](https://publicsuffix.org/), packed inside OkHttp | in the app | [MPL 2.0](https://www.mozilla.org/en-US/MPL/2.0/) |
| [ONNX Runtime](https://github.com/microsoft/onnxruntime) by Microsoft | in the app | MIT, below |
| [Silero VAD](https://github.com/snakers4/silero-vad) | downloaded with the speech models or Wake by name | MIT |
| [Moonshine](https://huggingface.co/onnx-community/moonshine-base-ONNX) speech model (English) | downloaded when you choose on-device speech | MIT |
| AI4Bharat IndicConformer speech model (Telugu), as [packed by nmukthap](https://huggingface.co/nmukthap/vertexvoice-indic) | downloaded when you choose on-device speech | MIT, the pack [Apache 2.0](third-party-licenses/Apache-2.0.txt) |
| Gradle wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper`) | in this repository, only for building | [Apache 2.0](third-party-licenses/Apache-2.0.txt) |

## The everyday speech data set

    MIT License
    
    Copyright (c) 2025 Shivani_kanchibotla
    
    Permission is hereby granted, free of charge, to any person obtaining a copy
    of this software and associated documentation files (the "Software"), to deal
    in the Software without restriction, including without limitation the rights
    to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
    copies of the Software, and to permit persons to whom the Software is
    furnished to do so, subject to the following conditions:
    
    The above copyright notice and this permission notice shall be included in all
    copies or substantial portions of the Software.
    
    THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
    IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
    FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
    AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
    LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
    OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
    SOFTWARE.

## ONNX Runtime

    MIT License

    Copyright (c) Microsoft Corporation

    Permission is hereby granted, free of charge, to any person obtaining a copy
    of this software and associated documentation files (the "Software"), to deal
    in the Software without restriction, including without limitation the rights
    to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
    copies of the Software, and to permit persons to whom the Software is
    furnished to do so, subject to the following conditions:
    
    The above copyright notice and this permission notice shall be included in all
    copies or substantial portions of the Software.
    
    THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
    IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
    FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
    AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
    LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
    OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
    SOFTWARE.
