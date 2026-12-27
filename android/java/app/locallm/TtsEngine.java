package app.locallm;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.util.Log;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** aishell3 本地神经 TTS：sherpa-onnx + AudioTrack。全程不联网。 */
public class TtsEngine {
    private static final String TAG = "TtsEngine";
    private static OfflineTts tts;
    private static int sampleRate = 22050;
    private static int numSpeakers = 174;
    private static String state = "idle";
    private static String message = "未初始化";
    private static long lastMs = 0;
    private static String step = "start";
    private static AudioTrack track;
    private static volatile int playFrames = 0;
    /** 无锁判断是否已就绪：避免 UI 线程/JS 桥线程去等 init 的 synchronized 锁 */
    private static volatile boolean inited = false;

    static boolean isReady() { return inited; }

    static synchronized String diag() {
        return "{\"state\":\"" + state + "\",\"msg\":\"" + message.replace("\"", "'") + "\",\"rate\":" + sampleRate
                + ",\"speakers\":" + numSpeakers + ",\"ms\":" + lastMs + "}";
    }

    private static void unzipLib(Context ctx, String name, File outDir) throws Exception {
        File f = new File(outDir, name);
        InputStream is = ctx.getAssets().open("lib/" + name);
        OutputStream os = new FileOutputStream(f);
        byte[] buf = new byte[65536];
        int n;
        while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
        os.close(); is.close();
        f.setExecutable(true);
    }

    private static File ensureAssets(Context ctx) throws Exception {
        File dir = new File(ctx.getFilesDir(), "tts");
        File mark = new File(dir, "model.onnx");
        if (!mark.exists()) {
            dir.mkdirs();
            String[] files = { "model.onnx", "tokens.txt", "lexicon.txt", "speakers.txt",
                    "number.fst", "date.fst", "phone.fst", "new_heteronym.fst" };
            for (String f : files) {
                InputStream is = ctx.getAssets().open("tts/" + f);
                OutputStream os = new FileOutputStream(new File(dir, f));
                byte[] buf = new byte[65536];
                int n; while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
                os.close(); is.close();
            }
        }
        // 原生库：优先用 APK 的 lib/arm64-v8a，失败再从 assets 解包
        boolean loaded = false;
        try { System.loadLibrary("sherpa-onnx-jni"); loaded = true; } catch (Throwable t) {
            Log.w(TAG, "loadLibrary failed, fallback to assets: " + t);
        }
        if (loaded) return dir;
        File libDir = new File(ctx.getFilesDir(), "ttslib");
        if (!libDir.exists()) libDir.mkdirs();
        String[] libs = { "libonnxruntime.so", "libsherpa-onnx-c-api.so", "libsherpa-onnx-cxx-api.so", "libsherpa-onnx-jni.so" };
        for (String l : libs) {
            File f = new File(libDir, l);
            if (!f.exists() || f.length() == 0) unzipLib(ctx, l, libDir);
            try { System.load(f.getAbsolutePath()); } catch (Throwable t) { Log.w(TAG, "load " + l + ": " + t); }
        }
        return dir;
    }

    static synchronized String init(Context ctx) {
        if (tts != null) { state = "ready"; message = "已就绪"; inited = true; return diag(); }
        try {
            state = "loading"; step = "unpack";
            File dir = ensureAssets(ctx);
            message = "模型已解包，正在加载"; step = "loadEngine";
            OfflineTtsVitsModelConfig vits = OfflineTtsVitsModelConfig.builder()
                    .setModel(new File(dir, "model.onnx").getAbsolutePath())
                    .setTokens(new File(dir, "tokens.txt").getAbsolutePath())
                    .setLexicon(new File(dir, "lexicon.txt").getAbsolutePath())
                    .setNoiseScale(0.667f).setNoiseScaleW(0.8f).setLengthScale(1.0f)
                    .build();
            OfflineTtsModelConfig mc = OfflineTtsModelConfig.builder()
                    .setVits(vits).setNumThreads(2).setDebug(false).setProvider("cpu").build();
            String rules = new File(dir, "number.fst").getAbsolutePath() + ","
                    + new File(dir, "date.fst").getAbsolutePath() + ","
                    + new File(dir, "phone.fst").getAbsolutePath() + ","
                    + new File(dir, "new_heteronym.fst").getAbsolutePath();
            OfflineTtsConfig cfg = OfflineTtsConfig.builder().setModel(mc).setRuleFars(rules).build();
            step = "construct"; tts = new OfflineTts(cfg);
            step = "readInfo"; sampleRate = tts.getSampleRate();
            numSpeakers = tts.getNumSpeakers();
            state = "ready"; message = "已就绪"; inited = true;
        } catch (Throwable t) {
            state = "error"; message = String.valueOf(t); inited = false;
            Log.e(TAG, "init failed", t);
        }
        return diag();
    }

    static synchronized String speak(Context ctx, String text, int sid, float speed) {
        if (tts == null) return init(ctx);
        try {
            long t0 = System.currentTimeMillis();
            step = "generate"; GeneratedAudio audio = tts.generate(text, sid, speed);
            float[] s = audio.getSamples();
            lastMs = System.currentTimeMillis() - t0;
            if (s == null || s.length == 0) { state = "error"; message = "合成结果为空"; return diag(); }
            int rate = audio.getSampleRate();
            short[] pcm = new short[s.length];
            for (int i = 0; i < s.length; i++) {
                float v = s[i];
                if (v > 1f) v = 1f; if (v < -1f) v = -1f;
                pcm[i] = (short) (v * 32767);
            }
            stopPlay();
            int minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            step = "audioTrack"; track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(Math.max(minBuf, pcm.length * 2))
                    .setTransferMode(AudioTrack.MODE_STATIC).build();
            playFrames = pcm.length;
            track.write(pcm, 0, pcm.length);
            track.play();
            step = "ok"; state = "ready";
            message = "合成 " + lastMs + "ms / " + (pcm.length * 1000 / Math.max(1, rate)) + "ms 音频";
        } catch (Throwable t) {
            state = "error"; message = String.valueOf(t);
            Log.e(TAG, "speak failed", t);
        }
        return diag();
    }


    // ===================== ZipVoice 零样本克隆 =====================
    static OfflineTts zt;
    static String zState = "idle", zMsg = "未初始化", zStep = "start";

    static String zDiag() {
        return "{\"state\":\"" + zState + "\",\"msg\":\"" + zMsg.replace("\"", "'") + "\",\"step\":\"" + zStep + "\"}";
    }

    static void copyAssetTree(Context ctx, String from, File to) throws Exception {
        String[] kids = ctx.getAssets().list(from);
        if (kids == null || kids.length == 0) {
            InputStream is = ctx.getAssets().open(from);
            to.getParentFile().mkdirs();
            OutputStream os = new FileOutputStream(to);
            byte[] b = new byte[1 << 16]; int n;
            while ((n = is.read(b)) > 0) os.write(b, 0, n);
            os.close(); is.close();
            return;
        }
        to.mkdirs();
        for (String k : kids) copyAssetTree(ctx, from + "/" + k, new File(to, k));
    }

    static synchronized String initClone(Context ctx) {
        if (zt != null) { zState = "ready"; zMsg = "已就绪"; return zDiag(); }
        try {
            zStep = "unpack";
            File dir = new File(ctx.getFilesDir(), "zipvoice");
            if (!new File(dir, "decoder.int8.onnx").exists()) { dir.mkdirs(); copyAssetTree(ctx, "zipvoice", dir); }
            zStep = "loadLib";
            try { System.loadLibrary("sherpa-onnx-jni"); } catch (Throwable ignored) {}
            zStep = "construct";
            com.k2fsa.sherpa.onnx.OfflineTtsZipVoiceModelConfig zv = com.k2fsa.sherpa.onnx.OfflineTtsZipVoiceModelConfig.builder()
                    .setTokens(new File(dir, "tokens.txt").getAbsolutePath())
                    .setEncoder(new File(dir, "encoder.int8.onnx").getAbsolutePath())
                    .setDecoder(new File(dir, "decoder.int8.onnx").getAbsolutePath())
                    .setDataDir(new File(dir, "espeak-ng-data").getAbsolutePath())
                    .setLexicon(new File(dir, "lexicon.txt").getAbsolutePath())
                    .build();
            OfflineTtsModelConfig mc = OfflineTtsModelConfig.builder()
                    .setZipvoice(zv).setNumThreads(2).setDebug(false).setProvider("cpu").build();
            zt = new OfflineTts(OfflineTtsConfig.builder().setModel(mc).build());
            zStep = "ok"; zState = "ready"; zMsg = "就绪 · " + zt.getSampleRate() + "Hz";
        } catch (Throwable t) {
            zState = "error"; zMsg = String.valueOf(t);
            Log.e(TAG, "clone init failed", t);
        }
        return zDiag();
    }

    static float[] readWav(File f, int[] rateOut) throws Exception {
        byte[] all = new byte[(int) f.length()];
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        int off = 0, n;
        while (off < all.length && (n = in.read(all, off, all.length - off)) > 0) off += n;
        in.close();
        int rate = 22050, ch = 1, bits = 16, dataOff = 44, dataLen = all.length - 44;
        for (int i = 12; i + 8 < all.length; ) {
            String id = new String(all, i, 4, "ASCII");
            int size = (all[i + 4] & 0xFF) | ((all[i + 5] & 0xFF) << 8) | ((all[i + 6] & 0xFF) << 16) | ((all[i + 7] & 0xFF) << 24);
            if (id.equals("fmt ")) {
                ch = (all[i + 10] & 0xFF) | ((all[i + 11] & 0xFF) << 8);
                rate = (all[i + 12] & 0xFF) | ((all[i + 13] & 0xFF) << 8) | ((all[i + 14] & 0xFF) << 16);
                bits = (all[i + 22] & 0xFF) | ((all[i + 23] & 0xFF) << 8);
            } else if (id.equals("data")) {
                dataOff = i + 8; dataLen = Math.min(size, all.length - dataOff); break;
            }
            i += 8 + size + (size & 1);
        }
        int bytesPer = Math.max(1, bits / 8);
        int frames = dataLen / (bytesPer * ch);
        float[] out = new float[frames];
        for (int i = 0; i < frames; i++) {
            int p = dataOff + i * bytesPer * ch;
            int v;
            if (bits == 16) v = (short) ((all[p] & 0xFF) | (all[p + 1] << 8));
            else v = (all[p] & 0xFF) - 128;
            out[i] = v / (bits == 16 ? 32768f : 128f);
        }
        rateOut[0] = rate;
        return out;
    }

    static void playPcm(float[] s, int rate) {
        short[] pcm = new short[s.length];
        for (int i = 0; i < s.length; i++) {
            float v = s[i]; if (v > 1f) v = 1f; if (v < -1f) v = -1f;
            pcm[i] = (short) (v * 32767);
        }
        stopPlay();
        int minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(Math.max(minBuf, pcm.length * 2))
                .setTransferMode(AudioTrack.MODE_STATIC).build();
        track.write(pcm, 0, pcm.length);
        track.play();
    }

    static synchronized String cloneSpeak(Context ctx, String text, String ref, String refText, int steps) {
        if (zt == null) { initClone(ctx); if (!"ready".equals(zState)) return zDiag(); }
        try {
            zStep = "ref";
            File rf = new File(ref == null || ref.length() == 0 ? new File(ctx.getFilesDir(), "zipvoice/default_ref.wav").getAbsolutePath() : ref);
            if (!rf.exists()) rf = new File(ctx.getFilesDir(), "zipvoice/default_ref.wav");
            int[] sr = new int[1];
            float[] audio = readWav(rf, sr);
            com.k2fsa.sherpa.onnx.GenerationConfig gc = new com.k2fsa.sherpa.onnx.GenerationConfig();
            gc.setReferenceAudio(audio);
            gc.setReferenceSampleRate(sr[0]);
            if (refText != null && refText.trim().length() > 0) gc.setReferenceText(refText.trim());
            gc.setNumSteps(steps > 0 ? steps : 4);
            zStep = "generate";
            long t0 = System.currentTimeMillis();
            GeneratedAudio a = zt.generateWithConfigAndCallback(text, gc, samples -> 1);
            long ms = System.currentTimeMillis() - t0;
            float[] out = a.getSamples();
            if (out == null || out.length == 0) { zState = "error"; zMsg = "合成为空"; return zDiag(); }
            zStep = "play";
            playPcm(out, a.getSampleRate());
            zStep = "ok"; zState = "ready";
            zMsg = "合成 " + ms + "ms / " + (out.length * 1000 / Math.max(1, a.getSampleRate())) + "ms 音频";
        } catch (Throwable t) {
            zState = "error"; zMsg = String.valueOf(t);
            Log.e(TAG, "clone speak failed", t);
        }
        return zDiag();
    }

    static String saveRef(Context ctx, byte[] data) {
        try {
            File f = new File(ctx.getFilesDir(), "ref_user.wav");
            FileOutputStream os = new FileOutputStream(f);
            os.write(data); os.close();
            return f.getAbsolutePath();
        } catch (Throwable t) { return ""; }
    }

    static void stopPlay() {
        AudioTrack t = track;
        track = null;
        playFrames = 0;
        if (t != null) { try { t.stop(); } catch (Throwable ignored) {} try { t.release(); } catch (Throwable ignored) {} }
    }

    /** 是否正在出声（静态模式 AudioTrack：播放头到末尾或状态不再是 PLAYING 即视为播完） */
    static boolean isPlaying() {
        AudioTrack t = track;
        if (t == null) return false;
        try {
            if (t.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) return false;
            int head = t.getPlaybackHeadPosition();
            if (head > 0 && playFrames > 0 && head >= playFrames) return false;
            return true;
        } catch (Throwable e) { return false; }
    }
}
