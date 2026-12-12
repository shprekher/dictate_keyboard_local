# Suppressing `<unk>` in NeMo TDT decoding

## What this is

`tools/sherpa-onnx-tdt-unk-mask.patch` is a one-line behaviour change in sherpa-onnx's
`offline-transducer-greedy-search-nemo-decoder.cc` (`DecodeOneTDT`): before the token argmax, the
`<unk>` logit (index 0) is set to `-infinity`, so the decoder falls back to the next valid token.
Blank and duration logits are untouched, and non-TDT decoding is unchanged.

This addresses Parakeet's multilingual tokenizer lacking Cyrillic `ё`, which can otherwise surface
as `<unk>` in Russian transcripts. It is a runtime fix: no retraining, no second pass, no language
detector, and no modified model weights to host.

## Build

The patched `libsherpa-onnx-jni.so` replaces the prebuilt AAR's native library; the ONNX Runtime
`.so` and both JARs are unchanged. Dependencies and 4 KB ELF alignment match the prebuilt AAR.

```sh
git clone --depth 1 --branch v1.13.3 https://github.com/k2-fsa/sherpa-onnx.git sherpa-onnx
cd sherpa-onnx
git apply /path/to/sherpa-onnx-tdt-unk-mask.patch

export ANDROID_NDK="$HOME/Library/Android/sdk/ndk/29.0.14206865"
export SHERPA_ONNX_ANDROID_PLATFORM=android-26
export PATH="$HOME/Library/Android/sdk/cmake/4.1.2/bin:$PATH"
export BUILD_SHARED_LIBS=ON
bash build-android-arm64-v8a.sh

cp build-android-arm64-v8a/install/lib/libsherpa-onnx-jni.so \
  app/src/main/jniLibs/arm64-v8a/libsherpa-onnx-jni.so
```

The script downloads ONNX Runtime 1.24.3 and builds the JNI library. If `wget` is unavailable, a
small `curl -L -C - --fail --silent --show-error -o <file> <url>` shim works for its downloads.

## Verification

The same suppression was first validated by adding a single `Add` node with a `-1e9` bias at index 0
to `parakeet-tdt-0.6b-v3-joiner.int8.onnx` (8,192 tokens + blank + durations, 8,198 outputs).
On audio where the original decoder produced `Ещ<unk>.`, `Сво<unk>.`, `Съ<unk>мка.` and
`Т<unk>мный.`, the masked decoder produced `Ещ.`, `Свое.`, `Съемка.` and `Темный.`. English and
silence/noise were unchanged. The C++ patch applies the same suppression in the TDT argmax.
