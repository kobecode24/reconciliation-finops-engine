package com.finops.worker.matching;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Finds the items whose amounts add up to a target. */
final class SubsetFinder {

    private final long[] amounts;
    private final int maxSize;
    private final List<int[]> found = new ArrayList<>();

    private SubsetFinder(long[] amounts, int maxSize) {
        this.amounts = amounts;
        this.maxSize = maxSize;
    }

    /**
     * @param amounts positive and sorted in descending order
     * @return the indexes of at most two combinations of 2 to {@code maxSize} amounts. Two are
     * enough to know that the solution is not unique.
     */
    static List<int[]> find(long[] amounts, long target, int maxSize) {
        SubsetFinder finder = new SubsetFinder(amounts, maxSize);
        finder.search(0, target, new int[maxSize], 0);
        return finder.found;
    }

    private void search(int from, long rest, int[] chosen, int size) {
        if (rest == 0) {
            if (size >= 2) {
                found.add(Arrays.copyOf(chosen, size));
            }
            return;
        }
        for (int i = from; i < amounts.length && size < maxSize && found.size() < 2; i++) {
            // Amounts only get smaller: if even the largest ones do not reach the rest, stop
            if (amounts[i] * (maxSize - size) < rest) {
                return;
            }
            if (amounts[i] <= rest) {
                chosen[size] = i;
                search(i + 1, rest - amounts[i], chosen, size + 1);
            }
        }
    }
}
