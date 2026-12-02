package com.deepwater.writing;

import java.util.List;

/**
 * One check of a handwritten text, shaped like a teacher's red-pen marking: what was written, how many words
 * (and the deduction when there are too few), each mistake marked with its correction, the task points that are
 * missing, four 0-25 criteria, the final percent and a short comment.
 *
 * @param transcript      the text as read from the photo, with the learner's mistakes kept
 * @param words           words counted in the transcript
 * @param penaltyPercent  deduction for length outside the task's range
 * @param scorePercent    0-100 after the deduction
 * @param comment         the teacher-style comment in the language being learned
 * @param commentEnglish  the same comment in simple English
 * @param legibility      a note when parts could not be read, or null
 * @param markedBy        AI or TEACHER
 */
public record WritingCheck(String transcript, int words, int minWords, int maxWords, int penaltyPercent,
                           List<Mark> marks, List<String> missingPoints, Criteria criteria, int scorePercent,
                           String level, String comment, String commentEnglish, String legibility, String markedBy) {

    /** type: SPELLING, CAPITALS, GRAMMAR, WORD, PUNCTUATION or OTHER. */
    public record Mark(String original, String corrected, String type, String explanation) {}

    public record Criteria(int task, int coherence, int vocabulary, int grammar) {
        int total() { return task + coherence + vocabulary + grammar; }
    }
}
