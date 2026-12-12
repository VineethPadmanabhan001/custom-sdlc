package aisdlc.engine;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/** What {@code aisdlc step} prints: the single next step (DD-19). Empty fields are left out of the JSON. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonPropertyOrder({"kind", "id", "token", "open", "feature", "stage", "message", "agent", "ask", "human", "reason"})
public class Answer {

    public static final String AGENT = "agent";
    public static final String ASK = "ask";
    public static final String HUMAN = "human";
    public static final String STOP = "stop";
    public static final String DONE = "done";

    public String kind;
    public String id;
    /** Only in the answer to the front end that asked, and only the first time. */
    public String token;
    /** True when this is an answer that was open already (shown again without its token). */
    public Boolean open;
    public String feature;
    public Integer stage;
    public String message;
    public Agent agent;
    public Ask ask;
    public Human human;
    public String reason;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonPropertyOrder({"name", "model", "brief"})
    public static class Agent {
        public String name;
        public String model;
        public String brief;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonPropertyOrder({"questionId", "question", "why", "recommended", "blocking", "stakes", "record"})
    public static class Ask {
        public String questionId;
        public String question;
        public String why;
        public String recommended;
        public boolean blocking;
        public String stakes;
        public String record;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonPropertyOrder({"action", "command"})
    public static class Human {
        public String action;
        public String command;
    }

    static Answer of(String kind, String feature, int stage, String message) {
        Answer a = new Answer();
        a.kind = kind;
        a.feature = feature;
        a.stage = stage;
        a.message = message;
        return a;
    }
}
