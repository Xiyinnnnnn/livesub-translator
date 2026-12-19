package dev.davidv.translator.livesub.capture;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Looper;
import java.io.OutputStream;
import java.lang.reflect.Method;

/**
 * LiveSub 采音 helper（Java 版，替代 Gemini 的 Kotlin+REMOTE_SUBMIX 实现）。
 * 必须 uid=1000 起（uid0 被 audioflinger 拒）：
 *   su 1000 -c "exec app_process64 -Djava.class.path=<dex> /system/bin CaptureHelperMain livesub_pcm media 0"
 * 参数：sockName [media|game|unknown] [secs，0=一直跑]
 * 帧协议：[4B LE len][PCM16 LE]；AudioMix sink 固定 16 kHz 单声道。
 * 退出：socket 断开或到秒数；不留后台进程。
 */
public class CaptureHelperMain {
    static final int RATE = 16000, FRAME = 640;
    static Object policyRef;

    static void log(String s) { System.out.println("[helper] " + s); System.out.flush(); }

    static Context systemCtx() throws Exception {
        Looper.prepareMainLooper();
        Class<?> at = Class.forName("android.app.ActivityThread");
        Method sm = at.getDeclaredMethod("systemMain"); sm.setAccessible(true);
        Object th = sm.invoke(null);
        Method gsc = at.getDeclaredMethod("getSystemContext"); gsc.setAccessible(true);
        return (Context) gsc.invoke(th);
    }

    static AudioRecord openPolicyMix(Context ctx, int usage) {
        try {
            final String P = "android.media.audiopolicy.";
            Class<?> R = Class.forName(P + "AudioMixingRule"), RB = Class.forName(P + "AudioMixingRule$Builder");
            Class<?> M = Class.forName(P + "AudioMix"), MB = Class.forName(P + "AudioMix$Builder");
            Class<?> POL = Class.forName(P + "AudioPolicy"), PB = Class.forName(P + "AudioPolicy$Builder");
            Object rb = RB.getConstructor().newInstance();
            RB.getMethod("setTargetMixRole", int.class).invoke(rb, R.getField("MIX_ROLE_PLAYERS").getInt(null));
            Object attr = new AudioAttributes.Builder().setUsage(usage).build();
            RB.getMethod("addMixRule", int.class, Object.class).invoke(rb,
                    R.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null), attr);
            RB.getMethod("allowPrivilegedPlaybackCapture", boolean.class).invoke(rb, true);
            Object rule = RB.getMethod("build").invoke(rb);
            Object mb = MB.getConstructor(R).newInstance(rule);
            MB.getMethod("setFormat", AudioFormat.class).invoke(mb, new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build());
            MB.getMethod("setRouteFlags", int.class).invoke(mb, M.getField("ROUTE_FLAG_LOOP_BACK_RENDER").getInt(null));
            Object mix = MB.getMethod("build").invoke(mb);
            Object pb = PB.getConstructor(Context.class).newInstance(ctx);
            PB.getMethod("addMix", M).invoke(pb, mix);
            Object policy = PB.getMethod("build").invoke(pb);
            Method reg = AudioManager.class.getDeclaredMethod("registerAudioPolicyStatic", POL);
            reg.setAccessible(true);
            int st = (Integer) reg.invoke(null, policy);
            log("usage=" + usage + " 注册 status=" + st);
            if (st != 0) return null;
            AudioRecord rec = (AudioRecord) POL.getMethod("createAudioRecordSink", M).invoke(policy, mix);
            policyRef = policy;
            log("sink state=" + rec.getState() + " rate=" + rec.getSampleRate());
            return rec;
        } catch (Throwable t) { log("异常 " + t); return null; }
    }

    static LocalSocket connectRetry(String name, int tries) {
        for (int i = 0; i < tries; i++) {
            try {
                LocalSocket s = new LocalSocket();
                s.connect(new LocalSocketAddress(name, LocalSocketAddress.Namespace.ABSTRACT));
                return s;
            } catch (Throwable t) {
                try { Thread.sleep(200); } catch (InterruptedException ignored) {}
            }
        }
        return null;
    }

    public static void main(String[] a) throws Exception {
        String sockName = a.length > 0 ? a[0] : "livesub_pcm";
        int usage = AudioAttributes.USAGE_MEDIA;
        if (a.length > 1 && a[1].equals("game")) usage = AudioAttributes.USAGE_GAME;
        if (a.length > 1 && a[1].equals("unknown")) usage = AudioAttributes.USAGE_UNKNOWN;
        int secs = a.length > 2 ? Integer.parseInt(a[2]) : 0;
        log("uid=" + android.os.Process.myUid() + " usage=" + usage + " secs=" + secs + " sock=" + sockName);
        if (android.os.Process.myUid() != 1000) log("警告：非 uid1000，audioflinger 可能拒绝");
        AudioRecord rec = openPolicyMix(systemCtx(), usage);
        if (rec == null || rec.getState() != AudioRecord.STATE_INITIALIZED) { log("sink 不可用"); System.exit(2); }
        LocalSocket sock = connectRetry(sockName, 25);
        if (sock == null) { log("socket 连不上"); System.exit(3); }
        OutputStream os = sock.getOutputStream();
        byte[] buf = new byte[FRAME];
        byte[] hdr = new byte[4];
        rec.startRecording();
        long t0 = System.currentTimeMillis();
        int frames = 0, total = 0, peak = 0;
        try {
            while (secs <= 0 || System.currentTimeMillis() - t0 < secs * 1000L) {
                int n = rec.read(buf, 0, FRAME);
                if (n <= 0) { Thread.sleep(10); continue; }
                hdr[0] = (byte)(n & 0xff); hdr[1] = (byte)((n >> 8) & 0xff); hdr[2] = 0; hdr[3] = 0;
                os.write(hdr);
                os.write(buf, 0, n);
                total += n; frames++;
                for (int i = 0; i + 1 < n; i += 2) {
                    int s = (short)((buf[i] & 0xff) | (buf[i + 1] << 8));
                    if (s > peak) peak = s; if (-s > peak) peak = -s;
                }
            }
            os.flush();
        } catch (Throwable t) {
            log("socket 断（app 侧关闭）: " + t);
        } finally {
            try { sock.close(); } catch (Throwable ignored) {}
            try { rec.stop(); rec.release(); } catch (Throwable ignored) {}
        }
        log("frames=" + frames + " total=" + total + " peak=" + peak);
        System.exit(0);
    }
}
