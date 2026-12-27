package com.lxs4spw.lx.download;

import com.google.gson.JsonObject;
import com.lxs4spw.lx.library.TrackRecord;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class AudioMetadataWriterTest {
    @Test
    void writesMp3Id3TagsCoverAndLyrics() throws Exception {
        Path dir = Files.createTempDirectory("lx-meta-mp3");
        Path file = dir.resolve("song.mp3");
        byte[] audio = "AUDIO-DATA-123".getBytes(StandardCharsets.US_ASCII);
        Files.write(file, audio);
        TrackRecord track = track();
        byte[] cover = new byte[]{(byte)0xff, (byte)0xd8, (byte)0xff, 0, 1, 2, 3, 4};
        assertTrue(AudioMetadataWriter.write(file, track, "[00:00.00]hello", cover));
        byte[] result = Files.readAllBytes(file);
        String probe = new String(result, StandardCharsets.ISO_8859_1);
        assertTrue(probe.startsWith("ID3"));
        assertTrue(probe.contains("TIT2"));
        assertTrue(probe.contains("TPE1"));
        assertTrue(probe.contains("USLT"));
        assertTrue(probe.contains("APIC"));
        assertArrayEquals(audio, Arrays.copyOfRange(result, result.length - audio.length, result.length));
    }

    @Test
    void writesFlacCommentCoverAndPreservesFrames() throws Exception {
        Path dir = Files.createTempDirectory("lx-meta-flac");
        Path file = dir.resolve("song.flac");
        byte[] streamInfo = new byte[34];
        byte[] audio = "FLAC-AUDIO-FRAMES".getBytes(StandardCharsets.US_ASCII);
        java.io.ByteArrayOutputStream flac = new java.io.ByteArrayOutputStream();
        flac.write(new byte[]{'f','L','a','C'});
        flac.write(0x80);
        flac.write(0); flac.write(0); flac.write(34);
        flac.write(streamInfo);
        flac.write(audio);
        Files.write(file, flac.toByteArray());
        TrackRecord track = track();
        byte[] cover = new byte[]{(byte)0xff, (byte)0xd8, (byte)0xff, 9, 8, 7, 6};
        assertTrue(AudioMetadataWriter.write(file, track, "[00:00.00]hello", cover));
        byte[] result = Files.readAllBytes(file);
        String probe = new String(result, StandardCharsets.ISO_8859_1);
        assertTrue(probe.startsWith("fLaC"));
        assertTrue(probe.contains("TITLE=Test Song"));
        assertTrue(probe.contains("LYRICS=[00:00.00]hello"));
        assertArrayEquals(audio, Arrays.copyOfRange(result, result.length - audio.length, result.length));
    }

    private static TrackRecord track() {
        JsonObject old = new JsonObject(); old.addProperty("source", "wy"); old.addProperty("songmid", "1");
        return new TrackRecord("abc", "wy", "Test Song", "Test Artist", "Test Album", 1000L, "", old);
    }
}
