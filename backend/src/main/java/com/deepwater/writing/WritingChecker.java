package com.deepwater.writing;

import java.util.List;

/** Reads a handwritten text from photos and marks it like a teacher. */
public interface WritingChecker {
    boolean available();

    /** Who sees the photos (shown to the learner before they hand in), or null when unavailable. */
    String sharesWith();

    WritingCheck check(WritingTasks.Task task, List<byte[]> jpegPages);

    WritingChecker OFF = new WritingChecker() {
        @Override public boolean available() { return false; }
        @Override public String sharesWith() { return null; }
        @Override public WritingCheck check(WritingTasks.Task task, List<byte[]> pages) {
            throw new IllegalStateException("The AI check is not set up.");
        }
    };
}
