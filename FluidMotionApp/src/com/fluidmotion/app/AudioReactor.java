package com.fluidmotion.app;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

public class AudioReactor {
    public interface Listener {
        void onLevels(float bass, float mid, float treble, float energy, boolean beat);
    }

    private final Listener listener;
    private volatile boolean running = false;
    private Thread thread;
    private AudioRecord recorder;

    public AudioReactor(Listener listener) {
        this.listener = listener;
    }

    public boolean isRunning() {
        return running;
    }

    @SuppressLint("MissingPermission")
    public synchronized boolean start() {
        if (running) return true;
        int sampleRate = 22050;
        int minBuf = AudioRecord.getMinBufferSize(sampleRate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) {
            sampleRate = 44100;
            minBuf = AudioRecord.getMinBufferSize(sampleRate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        }
        if (minBuf <= 0) return false;

        int bufSize = Math.max(minBuf, 2048);
        try {
            recorder = new AudioRecord(MediaRecorder.AudioSource.MIC,
                    sampleRate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufSize);
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                recorder.release();
                recorder = null;
                return false;
            }
            recorder.startRecording();
        } catch (Throwable t) {
            if (recorder != null) {
                try { recorder.release(); } catch (Throwable ignored) {}
                recorder = null;
            }
            return false;
        }

        running = true;
        final int readSize = 512;
        thread = new Thread(() -> {
            short[] buf = new short[readSize];
            float smoothBass = 0f, smoothMid = 0f, smoothTreble = 0f, smoothEnergy = 0f;
            float avgEnergy = 0.05f;
            long lastBeatMs = 0L;
            float prevLp = 0f, prevHp = 0f;

            while (running) {
                AudioRecord rec = recorder;
                if (rec == null) break;
                int n = rec.read(buf, 0, buf.length);
                if (n <= 0) continue;

                float sumSq = 0f;
                float bassSq = 0f;
                float trebleSq = 0f;
                float lp = prevLp;
                for (int i = 0; i < n; i++) {
                    float s = buf[i] / 32768f;
                    sumSq += s * s;
                    // Simple 1-pole low-pass for bass isolation
                    lp += 0.08f * (s - lp);
                    bassSq += lp * lp;
                    float hp = s - prevHp;
                    prevHp = s;
                    trebleSq += hp * hp;
                }
                prevLp = lp;

                float energy = (float) Math.sqrt(sumSq / n) * 4.2f;
                float bass = (float) Math.sqrt(bassSq / n) * 5.6f;
                float treble = (float) Math.sqrt(trebleSq / n) * 2.8f;
                float mid = Math.max(0f, energy - bass * 0.45f - treble * 0.25f);

                smoothBass = smoothBass * 0.65f + Math.min(2f, bass) * 0.35f;
                smoothMid = smoothMid * 0.65f + Math.min(2f, mid) * 0.35f;
                smoothTreble = smoothTreble * 0.65f + Math.min(2f, treble) * 0.35f;
                smoothEnergy = smoothEnergy * 0.65f + Math.min(2f, energy) * 0.35f;

                avgEnergy = avgEnergy * 0.96f + smoothEnergy * 0.04f;
                long now = System.currentTimeMillis();
                boolean beat = false;
                if (smoothBass > avgEnergy * 1.48f && smoothBass > 0.24f && (now - lastBeatMs) > 220L) {
                    beat = true;
                    lastBeatMs = now;
                }

                if (listener != null) {
                    listener.onLevels(smoothBass, smoothMid, smoothTreble, smoothEnergy, beat);
                }
            }
        }, "FluidiaAudio");
        thread.setDaemon(true);
        thread.start();
        return true;
    }

    public synchronized void stop() {
        running = false;
        if (recorder != null) {
            try { recorder.stop(); } catch (Throwable ignored) {}
            try { recorder.release(); } catch (Throwable ignored) {}
            recorder = null;
        }
        if (thread != null) {
            try { thread.join(200); } catch (InterruptedException ignored) {}
            thread = null;
        }
        if (listener != null) {
            listener.onLevels(0f, 0f, 0f, 0f, false);
        }
    }
}
