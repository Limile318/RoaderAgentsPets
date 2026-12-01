package com.roaderagent.core.role;

import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.EventKind;

import java.util.ArrayList;
import java.util.List;

/**
 * The whitelist of event facts that may be sent to the pet model. Every field is either a fixed
 * enum label or a value copied from the trusted Agent-level projection. Raw prompts, commands,
 * tool output, paths, session ids, request ids and form text never enter this object.
 *
 * @param agent trusted Agent display name
 * @param event trusted event kind name
 * @param state trusted public state label
 * @param action optional permission action category
 * @param question optional user-question category
 * @param topic optional current-turn topic category
 * @param stage optional current-turn stage category
 */
public record ReplyEventFacts(
        String agent,
        String event,
        String state,
        String action,
        String question,
        String topic,
        String stage)
{
    /** Optional context fields allowed to be sent along with the base event facts. */
    public static final int OPTIONAL_FIELD_COUNT = 4;

    public ReplyEventFacts
    {
        agent = safeAgent(agent);
        event = safeEvent(event);
        state = safeState(state);
        action = Action.parse(action).map(Action::label).orElse(null);
        question = Question.parse(question).map(Question::label).orElse(null);
        String parsedTopic = Topic.parse(topic).map(Topic::label).orElse(null);
        String parsedStage = Stage.parse(stage).map(Stage::label).orElse(null);
        if (parsedTopic == null && parsedStage == null)
        {
            parsedStage = Stage.parse(topic).map(Stage::label).orElse(null);
        }
        topic = parsedTopic;
        stage = parsedStage;
    }

    /**
     * Permission action categories that a trusted adapter may confirm. Tool names alone are not
     * enough; an adapter must observe an explicit structured action.
     */
    public enum Action
    {
        NETWORK("联网"),
        READ("读取"),
        WRITE("写入"),
        EXECUTE("执行");

        private final String label;

        Action(String label)
        {
            this.label = label;
        }

        public String label()
        {
            return label;
        }

        /**
         * Maps an explicit source action value to a fixed category.
         *
         * @param value source value
         * @return category or empty
         */
        public static java.util.Optional<Action> parse(String value)
        {
            if (value == null || value.isBlank())
            {
                return java.util.Optional.empty();
            }
            String normalized = value.strip().toLowerCase(java.util.Locale.ROOT);
            if (normalized.equals("network") || normalized.equals("net")
                    || normalized.equals("联网") || normalized.contains("http")
                    || normalized.contains("fetch") || normalized.contains("browser"))
            {
                return java.util.Optional.of(NETWORK);
            }
            if (normalized.equals("read") || normalized.equals("读取")
                    || normalized.contains("read_file"))
            {
                return java.util.Optional.of(READ);
            }
            if (normalized.equals("write") || normalized.equals("写入")
                    || normalized.contains("write_file") || normalized.contains("edit"))
            {
                return java.util.Optional.of(WRITE);
            }
            if (normalized.equals("execute") || normalized.equals("exec")
                    || normalized.equals("run") || normalized.equals("执行"))
            {
                return java.util.Optional.of(EXECUTE);
            }
            return java.util.Optional.empty();
        }
    }

    /** Question categories confirmed by a verified form/control schema. */
    public enum Question
    {
        CHOICE("选项选择"),
        CONFIRM("信息确认");

        private final String label;

        Question(String label)
        {
            this.label = label;
        }

        public String label()
        {
            return label;
        }

        public static java.util.Optional<Question> parse(String value)
        {
            if (value == null || value.isBlank())
            {
                return java.util.Optional.empty();
            }
            String normalized = value.strip().toLowerCase(java.util.Locale.ROOT);
            if (normalized.equals("choice") || normalized.equals("select")
                    || normalized.equals("option") || normalized.equals("选项选择"))
            {
                return java.util.Optional.of(CHOICE);
            }
            if (normalized.equals("confirm") || normalized.equals("confirmation")
                    || normalized.equals("boolean") || normalized.equals("信息确认"))
            {
                return java.util.Optional.of(CONFIRM);
            }
            return java.util.Optional.empty();
        }
    }

    /** Topics that may be inferred only from a verified current-turn record. */
    public enum Topic
    {
        TEST("测试"),
        DOCS("文档"),
        BUILD("构建"),
        REVIEW("审查");

        private final String label;

        Topic(String label)
        {
            this.label = label;
        }

        public String label()
        {
            return label;
        }

        public static java.util.Optional<Topic> parse(String value)
        {
            if (value == null || value.isBlank())
            {
                return java.util.Optional.empty();
            }
            String normalized = value.strip().toLowerCase(java.util.Locale.ROOT);
            if (normalized.equals("test") || normalized.equals("tests")
                    || normalized.equals("测试"))
            {
                return java.util.Optional.of(TEST);
            }
            if (normalized.equals("docs") || normalized.equals("doc")
                    || normalized.equals("documentation") || normalized.equals("文档"))
            {
                return java.util.Optional.of(DOCS);
            }
            if (normalized.equals("build") || normalized.equals("构建"))
            {
                return java.util.Optional.of(BUILD);
            }
            if (normalized.equals("review") || normalized.equals("审查"))
            {
                return java.util.Optional.of(REVIEW);
            }
            return java.util.Optional.empty();
        }
    }

    /** Current-turn stage categories. */
    public enum Stage
    {
        WAITING("等待"),
        ENDED("结束"),
        COMPLETED("完成"),
        FAILED("失败"),
        INTERRUPTED("中断"),
        PROGRESS("进度");

        private final String label;

        Stage(String label)
        {
            this.label = label;
        }

        public String label()
        {
            return label;
        }

        public static java.util.Optional<Stage> parse(String value)
        {
            if (value == null || value.isBlank())
            {
                return java.util.Optional.empty();
            }
            String normalized = value.strip().toLowerCase(java.util.Locale.ROOT);
            for (Stage stage : values())
            {
                if (stage.name().equalsIgnoreCase(normalized)
                        || stage.label.equals(normalized))
                {
                    return java.util.Optional.of(stage);
                }
            }
            return java.util.Optional.empty();
        }
    }

    /**
     * Builds the base facts from the trusted projection without optional context.
     *
     * @param agent trusted Agent kind
     * @param kind trusted event kind
     * @return base facts
     */
    public static ReplyEventFacts base(AgentKind agent, EventKind kind)
    {
        return new ReplyEventFacts(agent == null ? null : agent.displayName(),
                kind == null ? null : kind.name(), stateOf(kind), null, null, null, null);
    }

    /**
     * Returns a copy with optional fields from a verified single-record extraction. The base
     * fields are never replaced by extracted values, so a mismatched record cannot change which
     * Agent or event is described.
     *
     * @param extracted extracted optional labels, null fields are ignored
     * @return facts with optional context
     */
    public ReplyEventFacts withOptional(ReplyEventFacts extracted)
    {
        if (extracted == null)
        {
            return this;
        }
        return new ReplyEventFacts(agent, event, state,
                action == null ? extracted.action : action,
                question == null ? extracted.question : question,
                topic == null ? extracted.topic : topic,
                stage == null ? extracted.stage : stage);
    }

    /**
     * Returns the optional categories in a stable order.
     *
     * @return non-null optional labels
     */
    public List<String> optionalLabels()
    {
        List<String> labels = new ArrayList<>();
        if (action != null)
        {
            labels.add("动作：" + action);
        }
        if (question != null)
        {
            labels.add("问题类别：" + question);
        }
        if (topic != null)
        {
            labels.add("主题：" + topic);
        }
        if (stage != null)
        {
            labels.add("阶段：" + stage);
        }
        return List.copyOf(labels);
    }

    /**
     * Indicates whether the base fields are complete enough for a model request.
     *
     * @return true when Agent, event and state are present
     */
    public boolean isBaseComplete()
    {
        return agent != null && event != null && state != null;
    }

    /**
     * Returns the optional context as a compact text block. Empty when no optional label exists.
     *
     * @return text block or empty string
     */
    public String optionalContext()
    {
        List<String> labels = optionalLabels();
        return labels.isEmpty() ? "" : String.join("\n", labels);
    }

    /**
     * Returns the base event block.
     *
     * @return text block
     */
    public String baseContext()
    {
        return "Agent：" + agent + "\n事件：" + event + "\n状态：" + state;
    }

    private static String stateOf(EventKind kind)
    {
        if (kind == null)
        {
            return null;
        }
        return switch (kind)
        {
            case PERMISSION_REQUEST, USER_QUESTION -> Stage.WAITING.label;
            case TURN_STOPPED -> Stage.ENDED.label;
            case TASK_COMPLETED -> Stage.COMPLETED.label;
            case ERROR, CONNECTION_LOST, EXECUTION_FAILED -> Stage.FAILED.label;
            case PROGRESS -> Stage.PROGRESS.label;
            default -> null;
        };
    }

    private static String safeAgent(String agent)
    {
        if (agent == null || agent.isBlank())
        {
            return null;
        }
        for (AgentKind kind : AgentKind.values())
        {
            if (kind.displayName().equals(agent) || kind.wireName().equalsIgnoreCase(agent))
            {
                return kind.displayName();
            }
        }
        return null;
    }

    private static String safeEvent(String event)
    {
        if (event == null || event.isBlank())
        {
            return null;
        }
        return EventKind.fromWire(event).map(Enum::name).orElse(null);
    }

    private static String safeState(String state)
    {
        return Stage.parse(state).map(Stage::label).orElse(null);
    }
}
