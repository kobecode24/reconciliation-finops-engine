package com.finops.worker.pdf;

/**
 * A word on a page.
 *
 * @param confidence 100 if the PDF contains the text, otherwise how sure the text recognition is
 */
record Word(String text, float left, float right, float top, float bottom, int confidence) {

    float center() {
        return (left + right) / 2;
    }

    float middle() {
        return (top + bottom) / 2;
    }

    float height() {
        return bottom - top;
    }

    Word join(Word next, String separator) {
        return new Word(text + separator + next.text, left, next.right, Math.min(top, next.top),
                Math.max(bottom, next.bottom), Math.min(confidence, next.confidence));
    }
}
