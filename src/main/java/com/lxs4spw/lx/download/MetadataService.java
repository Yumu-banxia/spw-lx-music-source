package com.lxs4spw.lx.download;

import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.library.CoverService;
import com.lxs4spw.lx.library.TrackRecord;
import com.lxs4spw.lx.lyrics.LyricService;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** 下载完成后的歌词、封面与音频标签处理。 */
final class MetadataService {
    private MetadataService() {}

    static void enrich(TrackRecord track, Path audioFile) {
        try {
            String lyric = LyricService.lyricsFor(track);
            if (lyric != null && !lyric.isBlank()) LyricService.fetchAndWriteSidecar(track, audioFile);
            byte[] cover = CoverService.coverForTrack(track.id());
            String lower = audioFile.getFileName().toString().toLowerCase(Locale.ROOT);
            boolean embedded = lower.endsWith(".mp3") || lower.endsWith(".flac");
            if (embedded) {
                AudioMetadataWriter.write(audioFile, track, lyric, cover);
            } else if (cover != null && cover.length > 0) {
                String ext = AudioMetadataWriter.imageMime(cover).equals("image/png") ? ".png" : ".jpg";
                String name = audioFile.getFileName().toString();
                int dot = name.lastIndexOf('.');
                Path sidecar = audioFile.resolveSibling((dot > 0 ? name.substring(0, dot) : name) + ".cover" + ext);
                Files.write(sidecar, cover);
            }
        } catch (Throwable t) {
            Log.d("metadata", "下载元数据完善失败：" + t);
        }
    }
}
