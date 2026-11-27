package com.evaluator.ai;

import com.evaluator.ai.dto.GradingResponse;
import com.evaluator.ai.dto.RubricResponse;
import com.evaluator.ai.dto.TranscriptionResponse;
import dev.langchain4j.model.chat.request.json.JsonSchema;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The JSON schemas sent to Gemini must be buildable from our response records (no API key needed). */
class GeminiSchemaTest {

    @Test
    void schemasCanBeBuiltForEveryResponseType() {
        for (Class<?> type : new Class<?>[]{RubricResponse.class, TranscriptionResponse.class, GradingResponse.class}) {
            JsonSchema schema = GeminiAiClient.schemaFor(type);
            assertNotNull(schema.rootElement(), type.getSimpleName());
        }
    }

    @Test
    void gradingSchemaContainsTheFieldsJavaChecks() {
        String schema = GeminiAiClient.schemaFor(GradingResponse.class).rootElement().toString();

        for (String field : new String[]{"pointIndex", "marksAwarded", "evidence", "itemIds", "confidence",
                "alternativeAnswer", "suspicious", "FULL", "PARTIAL", "MISSING", "WRONG"}) {
            assertTrue(schema.contains(field), "schema is missing " + field);
        }
    }

    @Test
    void everyFieldIsRequiredSoGeminiCannotSkipIt() {
        String schema = GeminiAiClient.schemaFor(RubricResponse.class).rootElement().toString();

        assertTrue(schema.contains("maxMarks") && schema.contains("required = [number, subPart, text, maxMarks"),
                "maxMarks and points were skipped by Gemini when optional: " + schema);
        assertTrue(!schema.contains("required = []"), "no object may have an empty required list");
    }

    @Test
    void codeFencesAreStripped() {
        assertEquals("{\"a\":1}", GeminiAiClient.stripCodeFence("```json\n{\"a\":1}\n```"));
        assertEquals("{\"a\":1}", GeminiAiClient.stripCodeFence("  {\"a\":1} "));
    }
}
