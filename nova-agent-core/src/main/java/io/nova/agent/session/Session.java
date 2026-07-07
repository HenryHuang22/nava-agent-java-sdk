package io.nova.agent.session;

import java.util.ArrayList;
import java.util.List;

public class Session {
    private final String id;
    private final List<Message> messages;
    private final int maxMessages;

    public Session(String id, List<Message> initial, int maxMessages) {
        this.id = id;
        this.messages = new ArrayList<>(initial);
        this.maxMessages = maxMessages;
    }

    public String id() { return id; }
    public List<Message> messages() {
        trim();
        return messages;
    }

    public void add(Message m) {
        messages.add(m);
        trim();
    }

    private void trim() {
        while (messages.size() > maxMessages) messages.remove(0);
    }
}
