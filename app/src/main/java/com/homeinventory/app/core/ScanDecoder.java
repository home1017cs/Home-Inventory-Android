package com.homeinventory.app.core;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.HybridBinarizer;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Offline barcode/QR decoder built on ZXing's pure-Java core.
 * Takes a camera luminance (Y) plane plus its clockwise rotation and returns
 * the first decoded code, or null when no code is visible.
 */
public final class ScanDecoder {
    public static final int MAX_CODE_LENGTH = 64;

    public static final class Result {
        public final String text;
        public final String format;

        public Result(String text, String format) {
            this.text = text;
            this.format = format;
        }
    }

    private final MultiFormatReader reader = new MultiFormatReader();
    private byte[] rotationScratch;

    public ScanDecoder() {
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        List<BarcodeFormat> formats = new ArrayList<>();
        formats.add(BarcodeFormat.QR_CODE);
        formats.add(BarcodeFormat.DATA_MATRIX);
        formats.add(BarcodeFormat.AZTEC);
        formats.add(BarcodeFormat.CODE_128);
        formats.add(BarcodeFormat.CODE_39);
        formats.add(BarcodeFormat.CODE_93);
        formats.add(BarcodeFormat.EAN_13);
        formats.add(BarcodeFormat.EAN_8);
        formats.add(BarcodeFormat.UPC_A);
        formats.add(BarcodeFormat.UPC_E);
        formats.add(BarcodeFormat.ITF);
        formats.add(BarcodeFormat.CODABAR);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, formats);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        hints.put(DecodeHintType.ALSO_INVERTED, Boolean.TRUE);
        hints.put(DecodeHintType.CHARACTER_SET, "UTF-8");
        reader.setHints(hints);
    }

    /** Trims outer whitespace and turns line breaks into spaces for safe storage in a single-line field. */
    public static String clean(String raw) {
        if (raw == null) return "";
        return raw.replace('\r', ' ').replace('\n', ' ').trim();
    }

    public static boolean isValidLength(String code) {
        return code != null && !code.isEmpty() && code.length() <= MAX_CODE_LENGTH;
    }

    /**
     * @param luminance grayscale bytes, row-major, width * height or longer
     * @param rotationDegrees clockwise rotation needed to make the frame upright (0, 90, 180, 270)
     * @return decoded code and format name, or null if nothing decoded
     */
    public Result decodeLuminance(byte[] luminance, int width, int height, int rotationDegrees) {
        if (luminance == null || width <= 0 || height <= 0) return null;
        if ((long) width * height > luminance.length) return null;

        int degrees = ((rotationDegrees % 360) + 360) % 360;
        if (degrees % 90 != 0) degrees = 0;

        byte[] data = luminance;
        int outWidth = width;
        int outHeight = height;
        if (degrees != 0) {
            data = rotateClockwise(luminance, width, height, degrees);
            if (degrees == 90 || degrees == 270) {
                outWidth = height;
                outHeight = width;
            }
        }

        PlanarYUVLuminanceSource source =
                new PlanarYUVLuminanceSource(data, outWidth, outHeight, 0, 0, outWidth, outHeight, false);
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
        try {
            com.google.zxing.Result decoded = reader.decodeWithState(bitmap);
            return new Result(decoded.getText(), decoded.getBarcodeFormat().name());
        } catch (ReaderException exc) {
            return null;
        } finally {
            reader.reset();
        }
    }

    private byte[] rotateClockwise(byte[] src, int width, int height, int degrees) {
        int needed = width * height;
        if (rotationScratch == null || rotationScratch.length < needed) {
            rotationScratch = new byte[needed];
        }
        byte[] dst = rotationScratch;
        if (degrees == 90) {
            // newWidth = height, newHeight = width; (x, y) -> (height - 1 - y, x)
            int newWidth = height;
            for (int y = 0; y < height; y++) {
                int rowStart = y * width;
                for (int x = 0; x < width; x++) {
                    dst[x * newWidth + (height - 1 - y)] = src[rowStart + x];
                }
            }
        } else if (degrees == 180) {
            for (int y = 0; y < height; y++) {
                int rowStart = y * width;
                int dstRowStart = (height - 1 - y) * width;
                for (int x = 0; x < width; x++) {
                    dst[dstRowStart + (width - 1 - x)] = src[rowStart + x];
                }
            }
        } else {
            // 270 clockwise: newWidth = height, newHeight = width; (x, y) -> (y, width - 1 - x)
            int newWidth = height;
            for (int y = 0; y < height; y++) {
                int rowStart = y * width;
                for (int x = 0; x < width; x++) {
                    dst[(width - 1 - x) * newWidth + y] = src[rowStart + x];
                }
            }
        }
        return dst;
    }
}
