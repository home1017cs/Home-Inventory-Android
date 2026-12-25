package com.homeinventory.app.core;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.common.BitMatrix;

import org.junit.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** JVM tests for the offline ZXing decoder used by the camera scanner. */
public class ScanDecoderTest {
    private static final class Frame {
        final byte[] luminance;
        final int width;
        final int height;

        Frame(byte[] luminance, int width, int height) {
            this.luminance = luminance;
            this.width = width;
            this.height = height;
        }
    }

    private static Frame generate(String content, BarcodeFormat format, int width, int height) throws Exception {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.MARGIN, 2);
        BitMatrix matrix = new MultiFormatWriter().encode(content, format, width, height, hints);
        int matrixWidth = matrix.getWidth();
        int matrixHeight = matrix.getHeight();
        byte[] luminance = new byte[matrixWidth * matrixHeight];
        for (int y = 0; y < matrixHeight; y++) {
            for (int x = 0; x < matrixWidth; x++) {
                luminance[y * matrixWidth + x] = (byte) (matrix.get(x, y) ? 0 : 255);
            }
        }
        return new Frame(luminance, matrixWidth, matrixHeight);
    }

    /** Independent CCW rotation that simulates the raw camera buffer for a given upright scene. */
    private static Frame rotateCounterClockwise(Frame frame, int degrees) {
        byte[] src = frame.luminance;
        int width = frame.width;
        int height = frame.height;
        switch (degrees) {
            case 90: {
                int newWidth = height;
                int newHeight = width;
                byte[] dst = new byte[width * height];
                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        int nx = y;
                        int ny = width - 1 - x;
                        dst[ny * newWidth + nx] = src[y * width + x];
                    }
                }
                return new Frame(dst, newWidth, newHeight);
            }
            case 180: {
                byte[] dst = new byte[width * height];
                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        dst[(height - 1 - y) * width + (width - 1 - x)] = src[y * width + x];
                    }
                }
                return new Frame(dst, width, height);
            }
            case 270: {
                int newWidth = height;
                int newHeight = width;
                byte[] dst = new byte[width * height];
                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        int nx = height - 1 - y;
                        int ny = x;
                        dst[ny * newWidth + nx] = src[y * width + x];
                    }
                }
                return new Frame(dst, newWidth, newHeight);
            }
            default:
                return frame;
        }
    }

    @Test
    public void decodesQrCode() throws Exception {
        Frame frame = generate("HOME-INV-0001", BarcodeFormat.QR_CODE, 320, 320);
        ScanDecoder.Result result = new ScanDecoder().decodeLuminance(
                frame.luminance, frame.width, frame.height, 0);
        assertNotNull(result);
        assertEquals("HOME-INV-0001", result.text);
        assertEquals("QR_CODE", result.format);
    }

    @Test
    public void decodesCode128AndEan13() throws Exception {
        Frame code128 = generate("INV-123456", BarcodeFormat.CODE_128, 460, 160);
        ScanDecoder.Result one = new ScanDecoder().decodeLuminance(
                code128.luminance, code128.width, code128.height, 0);
        assertNotNull(one);
        assertEquals("INV-123456", one.text);
        assertEquals("CODE_128", one.format);

        Frame ean13 = generate("5901234123457", BarcodeFormat.EAN_13, 460, 160);
        ScanDecoder.Result two = new ScanDecoder().decodeLuminance(
                ean13.luminance, ean13.width, ean13.height, 0);
        assertNotNull(two);
        assertEquals("5901234123457", two.text);
        assertEquals("EAN_13", two.format);
    }

    @Test
    public void correctsAllCameraRotations() throws Exception {
        Frame upright = generate("ROTATE-ME-987", BarcodeFormat.CODE_128, 480, 170);
        for (int degrees : new int[]{0, 90, 180, 270}) {
            Frame raw = rotateCounterClockwise(upright, degrees);
            ScanDecoder decoder = new ScanDecoder();
            ScanDecoder.Result result = decoder.decodeLuminance(
                    raw.luminance, raw.width, raw.height, degrees);
            assertNotNull("Expected decode at " + degrees + " degrees", result);
            assertEquals("ROTATE-ME-987", result.text);
            assertEquals("CODE_128", result.format);
        }
    }

    @Test
    public void ignoresFramesWithoutCodes() {
        byte[] blank = new byte[640 * 480];
        java.util.Arrays.fill(blank, (byte) 240);
        ScanDecoder decoder = new ScanDecoder();
        assertNull(decoder.decodeLuminance(blank, 640, 480, 0));
        assertNull(decoder.decodeLuminance(blank, 640, 480, 90));
        assertNull(decoder.decodeLuminance(null, 640, 480, 0));
        assertNull(decoder.decodeLuminance(new byte[10], 640, 480, 0));
    }

    @Test
    public void cleansAndValidatesCodes() {
        assertEquals("", ScanDecoder.clean(null));
        assertEquals("", ScanDecoder.clean("   \n "));
        assertEquals("123 456", ScanDecoder.clean("  123\n456 \r\n"));
        assertFalse(ScanDecoder.isValidLength(""));
        assertTrue(ScanDecoder.isValidLength("1"));
        assertTrue(ScanDecoder.isValidLength("x".repeat(ScanDecoder.MAX_CODE_LENGTH)));
        assertFalse(ScanDecoder.isValidLength("x".repeat(ScanDecoder.MAX_CODE_LENGTH + 1)));
    }
}
