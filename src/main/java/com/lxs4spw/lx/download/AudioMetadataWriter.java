package com.lxs4spw.lx.download;

import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.library.TrackRecord;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 为 MP3 写入 ID3v2.3 标签，为 FLAC 写入 Vorbis Comment 与 PICTURE 元数据块。 */
public final class AudioMetadataWriter {
    private AudioMetadataWriter() {}

    public static boolean write(Path audio, TrackRecord track, String lyrics, byte[] cover) {
        if (audio == null || track == null || !Files.isRegularFile(audio)) return false;
        String name = audio.getFileName().toString().toLowerCase(Locale.ROOT);
        try {
            if (name.endsWith(".mp3")) return writeMp3(audio, track, lyrics, cover);
            if (name.endsWith(".flac")) return writeFlac(audio, track, lyrics, cover);
        } catch (Throwable t) {
            Log.w("metadata", "写入音频标签失败 " + audio.getFileName() + "：" + t);
        }
        return false;
    }

    private static boolean writeMp3(Path audio, TrackRecord track, String lyrics, byte[] cover) throws Exception {
        long audioStart = 0L;
        try (RandomAccessFile in = new RandomAccessFile(audio.toFile(), "r")) {
            if (in.length() >= 10) {
                byte[] header = new byte[10];
                in.readFully(header);
                if (header[0] == 'I' && header[1] == 'D' && header[2] == '3') {
                    int size = syncsafe(header[6], header[7], header[8], header[9]);
                    boolean footer = (header[5] & 0x10) != 0;
                    audioStart = 10L + size + (footer ? 10L : 0L);
                }
            }
        }
        ByteArrayOutputStream tagBody = new ByteArrayOutputStream();
        addTextFrame(tagBody, "TIT2", track.title());
        addTextFrame(tagBody, "TPE1", track.artist());
        addTextFrame(tagBody, "TALB", track.album());
        addTextFrame(tagBody, "TPE2", track.artist());
        if (lyrics != null && !lyrics.isBlank()) addUsltFrame(tagBody, lyrics);
        if (cover != null && cover.length > 0) addApicFrame(tagBody, cover);
        int padding = 1024;
        int tagSize = tagBody.size() + padding;
        ByteArrayOutputStream tag = new ByteArrayOutputStream();
        tag.write(new byte[]{'I','D','3',3,0,0});
        tag.write(new byte[]{(byte)((tagSize >>> 21) & 0x7f), (byte)((tagSize >>> 14) & 0x7f),
                (byte)((tagSize >>> 7) & 0x7f), (byte)(tagSize & 0x7f)});
        tagBody.writeTo(tag);
        tag.write(new byte[padding]);
        Path temp = audio.resolveSibling(audio.getFileName() + ".meta.tmp");
        try (OutputStream out = Files.newOutputStream(temp);
             InputStream in = Files.newInputStream(audio)) {
            tag.writeTo(out);
            skipFully(in, audioStart);
            in.transferTo(out);
        }
        replace(temp, audio);
        return true;
    }

    private static void addTextFrame(ByteArrayOutputStream out, String id, String value) throws Exception {
        if (value == null || value.isBlank()) return;
        byte[] text = value.getBytes(StandardCharsets.UTF_16LE);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(1);
        data.write(0xff); data.write(0xfe);
        data.write(text);
        addFrame(out, id, data.toByteArray());
    }

    private static void addUsltFrame(ByteArrayOutputStream out, String lyrics) throws Exception {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(1);
        data.write(new byte[]{'x','x','x'});
        data.write(0xff); data.write(0xfe); data.write(0); data.write(0);
        data.write(0xff); data.write(0xfe);
        data.write(lyrics.getBytes(StandardCharsets.UTF_16LE));
        addFrame(out, "USLT", data.toByteArray());
    }

    private static void addApicFrame(ByteArrayOutputStream out, byte[] cover) throws Exception {
        String mime = imageMime(cover);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(0);
        data.write(mime.getBytes(StandardCharsets.ISO_8859_1));
        data.write(0);
        data.write(3);
        data.write(0);
        data.write(cover);
        addFrame(out, "APIC", data.toByteArray());
    }

    private static void addFrame(ByteArrayOutputStream out, String id, byte[] data) throws Exception {
        out.write(id.getBytes(StandardCharsets.ISO_8859_1));
        out.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(data.length).array());
        out.write(0); out.write(0);
        out.write(data);
    }

    private static boolean writeFlac(Path audio, TrackRecord track, String lyrics, byte[] cover) throws Exception {
        List<MetaBlock> kept = new ArrayList<>();
        long audioOffset;
        try (RandomAccessFile in = new RandomAccessFile(audio.toFile(), "r")) {
            byte[] magic = new byte[4];
            in.readFully(magic);
            if (!(magic[0] == 'f' && magic[1] == 'L' && magic[2] == 'a' && magic[3] == 'C')) return false;
            boolean last;
            do {
                int head = in.readUnsignedByte();
                last = (head & 0x80) != 0;
                int type = head & 0x7f;
                int length = (in.readUnsignedByte() << 16) | (in.readUnsignedByte() << 8) | in.readUnsignedByte();
                byte[] data = new byte[length];
                in.readFully(data);
                if (type != 1 && type != 4 && type != 6) kept.add(new MetaBlock(type, data));
            } while (!last);
            audioOffset = in.getFilePointer();
        }
        ByteArrayOutputStream comment = new ByteArrayOutputStream();
        writeVorbisComment(comment, track, lyrics);
        kept.add(new MetaBlock(4, comment.toByteArray()));
        if (cover != null && cover.length > 0) kept.add(new MetaBlock(6, pictureBlock(cover)));
        if (kept.isEmpty() || kept.get(0).type != 0) return false;
        Path temp = audio.resolveSibling(audio.getFileName() + ".meta.tmp");
        try (OutputStream out = Files.newOutputStream(temp);
             InputStream in = Files.newInputStream(audio)) {
            out.write(new byte[]{'f','L','a','C'});
            for (int i = 0; i < kept.size(); i++) {
                MetaBlock block = kept.get(i);
                if (block.data.length > 0xFFFFFF) return false;
                int header = (i == kept.size() - 1 ? 0x80 : 0) | (block.type & 0x7f);
                out.write(header);
                out.write((block.data.length >>> 16) & 0xff);
                out.write((block.data.length >>> 8) & 0xff);
                out.write(block.data.length & 0xff);
                out.write(block.data);
            }
            skipFully(in, audioOffset);
            in.transferTo(out);
        }
        replace(temp, audio);
        return true;
    }

    private static void writeVorbisComment(OutputStream out, TrackRecord track, String lyrics) throws Exception {
        String vendor = "SPW LX Music Bridge";
        List<String> comments = new ArrayList<>();
        comments.add("TITLE=" + track.title());
        comments.add("ARTIST=" + track.artist());
        comments.add("ALBUM=" + track.album());
        comments.add("ALBUMARTIST=" + track.artist());
        if (lyrics != null && !lyrics.isBlank()) comments.add("LYRICS=" + lyrics.replace('\n', ' ').replace('\r', ' '));
        writeLe32(out, vendor.getBytes(StandardCharsets.UTF_8).length);
        out.write(vendor.getBytes(StandardCharsets.UTF_8));
        writeLe32(out, comments.size());
        for (String comment : comments) {
            byte[] bytes = comment.getBytes(StandardCharsets.UTF_8);
            writeLe32(out, bytes.length);
            out.write(bytes);
        }
    }

    private static byte[] pictureBlock(byte[] image) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeBe32(out, 3);
        byte[] mime = imageMime(image).getBytes(StandardCharsets.ISO_8859_1);
        writeBe32(out, mime.length); out.write(mime);
        writeBe32(out, 0);
        int width = 0, height = 0, depth = 24;
        try {
            BufferedImage buffered = ImageIO.read(new ByteArrayInputStream(image));
            if (buffered != null) { width = buffered.getWidth(); height = buffered.getHeight(); }
        } catch (Throwable ignored) { }
        writeBe32(out, width); writeBe32(out, height); writeBe32(out, depth); writeBe32(out, 0);
        writeBe32(out, image.length); out.write(image);
        return out.toByteArray();
    }

    public static String imageMime(byte[] image) {
        if (image != null && image.length >= 8 && (image[0] & 0xff) == 0x89 && image[1] == 'P' && image[2] == 'N' && image[3] == 'G') return "image/png";
        return "image/jpeg";
    }

    private static void writeLe32(OutputStream out, int value) throws Exception {
        out.write(value & 0xff); out.write((value >>> 8) & 0xff); out.write((value >>> 16) & 0xff); out.write((value >>> 24) & 0xff);
    }

    private static void writeBe32(OutputStream out, int value) throws Exception {
        out.write((value >>> 24) & 0xff); out.write((value >>> 16) & 0xff); out.write((value >>> 8) & 0xff); out.write(value & 0xff);
    }

    private static int syncsafe(byte a, byte b, byte c, byte d) {
        return ((a & 0x7f) << 21) | ((b & 0x7f) << 14) | ((c & 0x7f) << 7) | (d & 0x7f);
    }

    private static void skipFully(InputStream in, long count) throws Exception {
        long remaining = count;
        while (remaining > 0) {
            long skipped = in.skip(remaining);
            if (skipped <= 0) { if (in.read() < 0) return; skipped = 1; }
            remaining -= skipped;
        }
    }

    private static void replace(Path temp, Path target) throws Exception {
        try { Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        catch (Throwable ignored) { Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING); }
    }

    private record MetaBlock(int type, byte[] data) {}
}
