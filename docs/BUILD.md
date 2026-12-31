# 构建说明

仓库只包含**自写源码**。二进制依赖（Android SDK、JDK、sherpa-onnx 预编译库、AISHELL-3 模型、llama-server、keystore）体积大或是第三方产物，不随仓库分发；下面列出来源与摆放位置。

## 1. 需要准备的目录（构建工作区 `build/`）

`tools/build.sh` 假定在一个和它配套的工作目录下运行，结构如下：

```
build/
├── build.sh                  # = 本仓库 tools/build.sh
├── patch.py                  # = 本仓库 web/patch.py
├── AndroidManifest.xml       # = 本仓库 android/AndroidManifest.xml
├── srcdir/app/locallm/*.java # = 本仓库 android/java/app/locallm/*.java
├── proj/
│   ├── res/                  # = 本仓库 android/res/
│   └── assets/
│       ├── www/index.html    # 由 web/index.html 复制后再跑 patch.py 得到
│       ├── bin/llama-server  # 见 §2.1
│       ├── lib/*.so          # 见 §2.2
│       └── tts/              # 见 §2.3
├── sdk/
│   ├── android-14/           # Android build-tools 34（aapt2/d8/zipalign/apksigner/dexdump）
│   └── android-34/android.jar
├── vendor/jdk-17*/bin/javac  # 任意 JDK 17（javac --release 8）
├── jcs/                      # sherpa-onnx Java API 的编译产物（§2.2）
├── jc/ jd/                   # 本工程 Java 编译产物与 classes.dex
└── keystore/ks.jks           # 自己的签名证书（alias/storepass/keypass 按 build.sh 里的 pass 改）
```

## 2. 依赖文件从哪来

### 2.1 `llama-server`（arm64）

用 NDK r27c 交叉编译 [llama.cpp](https://github.com/ggml-org/llama.cpp) 的 `llama-server` 目标（arm64-v8a，静态链接 libc++ 或把需要的 `.so` 一并带上）。

> **版本要求（3.30 起）**：必须用含 2026-12-28 合入的 MiniCPM-o 5.5 支持的源码（`llama.cpp` build b13762 及之后的 master；`tools/mtmd` 里有 `PROJECTOR_TYPE_MINICPMO5_5`，`src/llama-arch.cpp` 里有 `qwen35moe`）。3.30 用的是 2026-12-31 的 master（`1.2.0-dev`），产物 17 MB（stripped，只依赖 `libc/libm/libdl`）。

```bash
cmake -B build-android -G Ninja -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake \
      -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DCMAKE_BUILD_TYPE=Release \
      -DBUILD_SHARED_LIBS=OFF -DLLAMA_CURL=OFF -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF \
      -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_SERVER=ON
cmake --build build-android --target llama-server -j2
$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip --strip-unneeded build-android/bin/llama-server
# 产物 → proj/assets/bin/llama-server（首次启动 MainActivity 会解包到 filesDir/bin）
```

验证：`strings llama-server | grep -c qwen35moe` 与 `strings llama-server | grep -c minicpmo5_5` 均非 0；`llvm-readelf -d` 的 NEEDED 只有 `libm.so / libdl.so / libc.so`。

### 2.2 sherpa-onnx（离线 TTS）

- Java API 源文件：`sherpa-onnx-1.13.8/sherpa-onnx/java-api`，编译进 `jcs/`。
  （`javac --release 8 -classpath sdk/android-34/android.jar -d jcs <java-api 下所有 .java>`）
- 预编译 `lib/arm64-v8a/` 四个 `.so`：`libonnxruntime.so`、`libsherpa-onnx-c-api.so`、`libsherpa-onnx-cxx-api.so`、`libsherpa-onnx-jni.so`
  —— 来自 sherpa-onnx v1.13.8 的 Android JNI 包。放到 `proj/assets/lib/`，`build.sh` 会把它们注入 APK 的 `lib/arm64-v8a/`。
  `TtsEngine.java` 先 `System.loadLibrary("sherpa-onnx-jni")`，失败再回退到从 assets 解包。

### 2.3 AISHELL-3 VITS 模型（`proj/assets/tts/`）

来源：<https://huggingface.co/csukuangfj/vits-icefall-zh-aishell3>（国内可用 `https://hf-mirror.com/csukuangfj/vits-icefall-zh-aishell3`）

需要放入：`model.onnx`（30 MB）、`tokens.txt`、`lexicon.txt`、`speakers.txt`、`number.fst`、`date.fst`、`phone.fst`、`new_heteronym.fst`。

### 2.4 Java 编译 & dex

```bash
javac --release 8 -nowarn -classpath "sdk/android-34/android.jar:jcs" -d jc srcdir/app/locallm/*.java
d8 --release --min-api 28 --lib sdk/android-34/android.jar --output jd $(find jc jcs -name "*.class")
```

### 2.5 打补丁 → 打包 → 签名

```bash
cp web/index.html proj/assets/www/index.html
python3 web/patch.py proj/assets/www/index.html   # 需要和 proj 同级，或直接传路径
./build.sh 46 3.26                                 # versionCode / versionName
```

`build.sh` 会：aapt2 编译资源 + link → 塞入 `classes.dex` → 注入 4 个 `.so` 到 `lib/arm64-v8a/` → zipalign → apksigner 签名 → 输出 `DeepSeek-local-<VN>.apk`。

### 2.6 keystore 提醒

`build.sh` 里的 `--ks-pass pass:locallm --key-pass pass:locallm` 是开发时用的；**请换成你自己的证书和密码**。签名证书丢了就无法覆盖升级，只能卸载重装。

## 3. 目录里没有的东西

- 任何 `.gguf` 模型：用户自行在 App 内下载或导入。
- `web/index.html` 依赖的 CDN 资源（marked / KaTeX / highlight.js / wllama）：浏览器模式下联网加载；App 模式下本地推理不走它们。

## 4. 改动自检

- 改了 `web/index.html` 或 `web/patch.py` 后：先 `python3 web/patch.py <out.pdf>` 确认所有锚点断言都通过（`rep()` 找不到锚点会直接报错）。
- 把打补丁后的页面里所有 `<script>` 抽出来 `node --check` 一遍。
- 用 Playwright 或真机过一遍：发送消息、朗读 / 停止、知识库导入、切换模型。
---

## 改动后的回归检查（3.27 起）

```bash
python3 tools/static-check.py                 # 关键改动静态自检
python3 tools/check-js.py <已打补丁的 index.html>   # 每段 <script> 过 node --check
# 浏览器冒烟见 tests/README.md
```
