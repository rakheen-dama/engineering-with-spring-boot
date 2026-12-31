package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

/** {@code title} and {@code author} are null if the catalogue doesn't have the title. */
record Row(int rank, String titleId, String title, String author, long loans) {
}
