package com.finops.worker.pdf;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/**
 * Turns a scan that lay crooked. One degree moves the end of a line by its own height, and an amount
 * would end up in the row above.
 */
final class Deskew {

    private static final double MAX_DEGREES = 4;
    private static final double STEP = 0.1;
    private static final int WIDTH = 900;

    private Deskew() {
    }

    static BufferedImage straighten(BufferedImage page) {
        double angle = angle(page);
        return Math.abs(angle) < STEP ? page : draw(page, page.getWidth(), page.getHeight(), 1, -angle);
    }

    /** The angle at which the rows of pixels differ most: lines of text are dark, the space between them is not. */
    static double angle(BufferedImage page) {
        double scale = Math.min(1, WIDTH / (double) page.getWidth());
        int width = (int) (page.getWidth() * scale);
        int height = (int) (page.getHeight() * scale);
        BufferedImage small = draw(page, width, height, scale, 0);
        boolean[] dark = new boolean[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                dark[y * width + x] = (small.getRGB(x, y) & 0xFF) < 150;
            }
        }
        double best = 0;
        double bestScore = -1;
        int steps = (int) Math.round(MAX_DEGREES / STEP);
        for (int step = -steps; step <= steps; step++) {
            double angle = step * STEP;
            double score = score(dark, width, height, Math.tan(Math.toRadians(angle)));
            if (score > bestScore) {
                bestScore = score;
                best = angle;
            }
        }
        return best;
    }

    private static double score(boolean[] dark, int width, int height, double slope) {
        int[] rows = new int[height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (dark[y * width + x]) {
                    int row = (int) Math.round(y - x * slope);
                    if (row >= 0 && row < height) {
                        rows[row]++;
                    }
                }
            }
        }
        double score = 0;
        for (int y = 1; y < height; y++) {
            score += Math.pow(rows[y] - rows[y - 1], 2);
        }
        return score;
    }

    private static BufferedImage draw(BufferedImage page, int width, int height, double scale, double degrees) {
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D graphics = result.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(0, 0, width, height);
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        graphics.rotate(Math.toRadians(degrees), width / 2.0, height / 2.0);
        graphics.scale(scale, scale);
        graphics.drawImage(page, 0, 0, null);
        graphics.dispose();
        return result;
    }
}
