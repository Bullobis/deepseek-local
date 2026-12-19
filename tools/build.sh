#!/usr/bin/env bash
# DeepSeek(local) 打包脚本
# 用法：在包含 sdk/ vendor/ proj/ srcdir/ jcs/ jd/ keystore/ AndroidManifest.xml patch.py 的构建工作区里运行
#       ./build.sh <versionCode> <versionName>
# 工作区布局与每个依赖文件的来源见 docs/BUILD.md
set -e
cd "$(dirname "$0")"
VC=${1:-22}; VN=${2:-3.1}
rm -rf out && mkdir -p out
cp ../web/index.html proj/assets/www/index.html
[ -d proj/assets/www/assets ] || { mkdir -p proj/assets/www/assets && cp ../web/assets/*.svg proj/assets/www/assets/; }
python3 patch.py proj/assets/www/index.html
sed -i "s/android:versionCode=\"[0-9]*\"/android:versionCode=\"$VC\"/; s/android:versionName=\"[^\"]*\"/android:versionName=\"$VN\"/" AndroidManifest.xml
sdk/android-14/aapt2 compile --dir proj/res -o out/resources.zip
sdk/android-14/aapt2 link -o out/base.apk -I sdk/android-34/android.jar --manifest AndroidManifest.xml \
  -A proj/assets out/resources.zip --min-sdk-version 28 --target-sdk-version 28 \
  --version-code "$VC" --version-name "$VN"
DEX=old/classes.dex; [ -f jd/classes.dex ] && DEX=jd/classes.dex; cp $DEX out/classes.dex
(cd out && zip -q -X base.apk classes.dex)
python3 - <<'PYEOF'
import zipfile, os
libs = ['libonnxruntime.so','libsherpa-onnx-c-api.so','libsherpa-onnx-cxx-api.so','libsherpa-onnx-jni.so']
with zipfile.ZipFile('out/base.apk', 'a', zipfile.ZIP_DEFLATED) as z:
    for l in libs:
        z.write(os.path.join('proj/assets/lib', l), 'lib/arm64-v8a/' + l)
print('libs injected')
PYEOF
(cd out && ../sdk/android-14/zipalign -f 4 base.apk aligned.apk)
sdk/android-14/apksigner sign --ks keystore/ks.jks --ks-pass pass:locallm --key-pass pass:locallm \
  --min-sdk-version 28 --out "out/DeepSeek-local-$VN.apk" out/aligned.apk
cp "out/DeepSeek-local-$VN.apk" "../DeepSeek-local-$VN.apk"
echo "OK -> DeepSeek-local-$VN.apk  $VN ($VC)"
