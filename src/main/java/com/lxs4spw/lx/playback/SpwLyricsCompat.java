package com.lxs4spw.lx.playback;

import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.host.HostCompatibility;

/** 缓存 SPW-Lyrics 活动状态，避免两个歌词扩展同时抢占宿主歌词加载。 */
final class SpwLyricsCompat {
    private static final String TAG = "lyrics-compat";
    private static final Object LOCK = new Object();
    private static volatile boolean active;
    private static volatile long checkedAt;

    private SpwLyricsCompat() {}

    static boolean active() {
        long now = System.currentTimeMillis();
        if (now - checkedAt < 3_000L) return active;
        synchronized (LOCK) {
            now = System.currentTimeMillis();
            if (now - checkedAt < 3_000L) return active;
            boolean previous = active;
            active = HostCompatibility.spwLyricsActive();
            checkedAt = now;
            HostCompatibility.set("lyrics-provider", "歌词加载", active ? HostCompatibility.CapabilityStatus.DEGRADED : HostCompatibility.CapabilityStatus.AVAILABLE, active ? "SPW-Lyrics 活动，由对方管理富格式歌词" : "LX 歌词扩展接管");
            if (active != previous) {
                Log.i(TAG, active ? "检测到 SPW-Lyrics，LX 歌词扩展进入兼容模式" : "SPW-Lyrics 未启用，恢复 LX 歌词回退");
            }
            return active;
        }
    }
}
