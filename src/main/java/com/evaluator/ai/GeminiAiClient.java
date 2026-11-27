package com.evaluator.ai;

import com.evaluator.ai.dto.GradingResponse;
import com.evaluator.ai.dto.RubricResponse;
import com.evaluator.ai.dto.TranscriptionResponse;
import com.evaluator.config.AppConfig;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionType;
import com.evaluator.model.RubricPoint;
import com.evaluator.util.Json;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.chat.request.ResponseFormatType;
import dev.langchain4j.model.chat.request.json.JsonArraySchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonSchema;
import dev.langchain4j.model.chat.request.json.JsonSchemaElement;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.googleai.GeminiThinkingConfig;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.service.output.JsonSchemas;

import java.awt.image.BufferedImage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The real AI: Google Gemini through LangChain4j.
 *
 * <p>Every call uses STRUCTURED OUTPUT: we send a JSON schema generated from our response
 * records (e.g. {@link GradingResponse}), Gemini must answer in exactly that shape, and Jackson
 * maps the JSON back to the records. No free-text parsing.
 *
 * <p>We call the low-level {@code chat(ChatRequest)} instead of LangChain4j's AiServices so we
 * keep the raw JSON (stored in the DB for debugging) and the finish reason (to detect a
 * cut-off answer). Retries, backoff and quota handling are done by {@link AiCallExecutor},
 * so LangChain4j's own retries are switched off.
 *
 * <p>Temperature is not sent unless configured: Gemini 3.6+ ignores it (see PLAN.md, item 1).
 */
public class GeminiAiClient implements AiClient {

    /** Long edge of page images sent for Step A (they are already at most 2000 px). */
    private static final int PAGE_EDGE = 2000;
    /** Long edge of answer crops sent for Step B. */
    private static final int CROP_EDGE = 1200;
    /** At most this many crops per answer attempt, to limit tokens. */
    private static final int MAX_CROPS = 4;

    private final GoogleAiGeminiChatModel model;
    private final String modelName;
    private final PromptLoader prompts;
    private static final Map<Class<?>, JsonSchema> SCHEMAS = new ConcurrentHashMap<>();

    public GeminiAiClient(AppConfig config, PromptLoader prompts) {
        String apiKey = config.geminiApiKey();
        if (apiKey == null) {
            throw new IllegalStateException("GEMINI_API_KEY is not set. Set it, or turn on mock mode (ai.mockMode=true).");
        }
        this.modelName = config.geminiModel();
        this.prompts = prompts;

        var builder = GoogleAiGeminiChatModel.builder()
                .apiKey(apiKey)
                .modelName(modelName)
                .timeout(Duration.ofSeconds(config.getInt("gemini.timeoutSeconds")))
                .maxRetries(0);   // AiCallExecutor does the retrying
        Double temperature = config.getOptionalDouble("gemini.temperature");
        if (temperature != null) {
            builder.temperature(temperature);
        }
        String thinkingLevel = config.getOptionalString("gemini.thinkingLevel");
        if (thinkingLevel != null) {
            builder.thinkingConfig(GeminiThinkingConfig.builder().thinkingLevel(thinkingLevel).build());
        }
        this.model = builder.build();
    }

    @Override
    public String modelName() {
        return modelName;
    }

    // ---- rubric ---------------------------------------------------------------------------

    @Override
    public AiResult<RubricResponse> generateRubric(RubricRequest request) {
        String system = prompts.fill("rubric-generation", Map.of(
                "subject", request.subject(),
                "totalMarks", String.valueOf(request.totalMarks()),
                "instructions", orNone(request.teacherInstructions())));
        List<Content> content = new ArrayList<>();
        content.add(TextContent.from("Here is the question paper, then the answer key."));
        for (PageImage p : request.questionPaperPages()) {
            content.add(TextContent.from("QUESTION PAPER, page " + p.pageNo() + ":"));
            content.add(image(p.image(), PAGE_EDGE));
        }
        for (PageImage p : request.answerKeyPages()) {
            content.add(TextContent.from("ANSWER KEY, page " + p.pageNo() + ":"));
            content.add(image(p.image(), PAGE_EDGE));
        }
        return ask(system, content, RubricResponse.class, request.maxOutputTokens());
    }

    // ---- Step A ---------------------------------------------------------------------------

    @Override
    public AiResult<TranscriptionResponse> transcribe(TranscriptionRequest request) {
        String system = prompts.fill("transcription", Map.of(
                "pageCount", String.valueOf(request.pages().size()),
                "questionHint", orNone(request.questionPaperHint())));
        List<Content> content = new ArrayList<>();
        for (PageImage p : request.pages()) {
            content.add(TextContent.from("Page " + p.pageNo() + ":"));
            content.add(image(p.image(), PAGE_EDGE));
        }
        return ask(system, content, TranscriptionResponse.class, request.maxOutputTokens());
    }

    // ---- Step B ---------------------------------------------------------------------------

    @Override
    public AiResult<GradingResponse> grade(GradingRequest request) {
        // Only include the type rules for question types that appear in this request.
        Set<QuestionType> types = EnumSet.noneOf(QuestionType.class);
        request.items().forEach(i -> types.add(i.question().type()));
        StringBuilder typeRules = new StringBuilder();
        for (QuestionType t : types) {
            typeRules.append(prompts.load("type-" + t.name().toLowerCase())).append('\n');
        }
        String system = prompts.fill("grading-system", Map.of(
                "subject", request.subject(),
                "instructions", orNone(request.teacherInstructions()),
                "typeRules", typeRules.toString()));

        List<Content> content = new ArrayList<>();
        for (GradingItem item : request.items()) {
            content.add(TextContent.from(describe(item)));
            int crops = 0;
            for (BufferedImage crop : item.answerCrops()) {
                if (crops++ >= MAX_CROPS) {
                    break;
                }
                content.add(image(crop, CROP_EDGE));
            }
            if (item.referenceDiagram() != null) {
                content.add(TextContent.from("Reference diagram from the answer key for key=" + item.key() + ":"));
                content.add(image(item.referenceDiagram(), CROP_EDGE));
            }
        }
        return ask(system, content, GradingResponse.class, request.maxOutputTokens());
    }

    /** The text part of one question: rubric points numbered from 0, then the transcript. */
    private static String describe(GradingItem item) {
        Question q = item.question();
        StringBuilder sb = new StringBuilder();
        sb.append("=== key=").append(item.key())
          .append(" | type ").append(q.type())
          .append(" | max marks ").append(q.maxMarks()).append(" ===\n");
        sb.append("Question: ").append(q.text()).append('\n');
        sb.append("Rubric points:\n");
        for (int i = 0; i < q.points().size(); i++) {
            RubricPoint p = q.points().get(i);
            sb.append("  ").append(i).append(". ").append(p.text()).append(" (").append(p.marks()).append(")\n");
        }
        sb.append("<student_answer>\n").append(item.transcript()).append("</student_answer>\n");
        sb.append("Image crops of this answer follow:");
        return sb.toString();
    }

    // ---- the call itself ------------------------------------------------------------------

    private <T> AiResult<T> ask(String system, List<Content> content, Class<T> type, int maxTokens) {
        long start = System.currentTimeMillis();
        ChatRequest request = ChatRequest.builder()
                .messages(SystemMessage.from(system), UserMessage.from(content))
                .responseFormat(ResponseFormat.builder()
                        .type(ResponseFormatType.JSON)
                        .jsonSchema(schemaFor(type))
                        .build())
                .maxOutputTokens(maxTokens)
                .build();

        ChatResponse response = model.chat(request);
        String raw = response.aiMessage() == null ? null : response.aiMessage().text();
        String finish = response.finishReason() == null ? "UNKNOWN" : response.finishReason().name();

        if (response.finishReason() == FinishReason.LENGTH) {
            throw new InvalidAiResponseException("Answer was cut off (output token limit)", raw, finish, null);
        }
        if (raw == null || raw.isBlank()) {
            throw new InvalidAiResponseException("Empty answer", raw, finish, null);
        }
        try {
            T value = Json.read(stripCodeFence(raw), type);
            return new AiResult<>(value, raw, modelName, finish, System.currentTimeMillis() - start);
        } catch (IllegalArgumentException e) {
            throw new InvalidAiResponseException("Answer is not valid JSON for " + type.getSimpleName(), raw, finish, e);
        }
    }

    /**
     * JSON schema generated from a response record (cached; the records never change).
     *
     * <p>LangChain4j marks no field as required, and Gemini then leaves fields out (it skipped
     * maxMarks and points in live tests). So every field of every object is made required.
     */
    static JsonSchema schemaFor(Class<?> type) {
        return SCHEMAS.computeIfAbsent(type, t -> {
            JsonSchema generated = JsonSchemas.jsonSchemaFrom(t)
                    .orElseThrow(() -> new IllegalStateException("Cannot build a JSON schema for " + t));
            return JsonSchema.builder().name(generated.name()).rootElement(requireAll(generated.rootElement())).build();
        });
    }

    /** Copies a schema element with every object property marked required, all the way down. */
    static JsonSchemaElement requireAll(JsonSchemaElement element) {
        if (element instanceof JsonObjectSchema obj) {
            Map<String, JsonSchemaElement> props = new java.util.LinkedHashMap<>();
            obj.properties().forEach((name, child) -> props.put(name, requireAll(child)));
            return JsonObjectSchema.builder()
                    .description(obj.description())
                    .addProperties(props)
                    .required(new ArrayList<>(props.keySet()))
                    .build();
        }
        if (element instanceof JsonArraySchema arr) {
            return JsonArraySchema.builder().description(arr.description()).items(requireAll(arr.items())).build();
        }
        return element;
    }

    private static ImageContent image(BufferedImage image, int maxEdge) {
        return ImageContent.from(ImageEncoding.toJpegBase64(image, maxEdge), "image/jpeg");
    }

    /** Some models wrap JSON in ```json fences even in JSON mode; remove them. */
    static String stripCodeFence(String raw) {
        String s = raw.trim();
        if (s.startsWith("```")) {
            int firstNewline = s.indexOf('\n');
            int lastFence = s.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                return s.substring(firstNewline + 1, lastFence).trim();
            }
        }
        return s;
    }

    private static String orNone(String s) {
        return (s == null || s.isBlank()) ? "(none)" : s;
    }
}
