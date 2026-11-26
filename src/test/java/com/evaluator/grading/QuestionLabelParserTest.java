package com.evaluator.grading;

import com.evaluator.grading.QuestionLabelParser.ParsedLabel;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuestionLabelParserTest {

    @ParameterizedTest(name = "\"{0}\" -> {1}")
    @CsvSource(delimiter = '|', value = {
            "Q3          | 3",
            "Q.3         | 3",
            "3.          | 3",
            "3)          | 3",
            "Ans 3       | 3",
            "Ans. 3      | 3",
            "Question 12 | 12",
            "q03         | 3",
            "3(a)        | 3a",
            "3 (b)       | 3b",
            "Q3a         | 3a",
            "Ans 5(B)    | 5b",
            "3a)         | 3a",
    })
    void readsTheQuestionNumberAndSubPart(String written, String expected) {
        assertEquals(expected, QuestionLabelParser.parse(written).orElseThrow().label());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Q3 contd.", "Q3 contd", "3 (continued)", "Q3 cont'd", "Ans 3 ctd"})
    void detectsContinuations(String written) {
        ParsedLabel label = QuestionLabelParser.parse(written).orElseThrow();
        assertEquals("3", label.label(), "the c of contd is not a sub-part");
        assertTrue(label.continuation());
    }

    @Test
    void plainLabelIsNotAContinuation() {
        assertFalse(QuestionLabelParser.parse("Q3").orElseThrow().continuation());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "Rough work", "contd.", "Answer"})
    void noNumberMeansNoLabel(String written) {
        assertTrue(QuestionLabelParser.parse(written).isEmpty());
    }

    @Test
    void continuationWithoutNumber() {
        assertTrue(QuestionLabelParser.isContinuationOnly("contd."));
        assertFalse(QuestionLabelParser.isContinuationOnly("Q3 contd."));
    }
}
