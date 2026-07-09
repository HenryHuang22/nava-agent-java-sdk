package io.nova.agent.session;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

public class Session {
    private final String id;
    private final List<Message> messages;
    private final int maxMessages;
    private final LinkedHashSet<String> activeSkills = new LinkedHashSet<>();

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

    /** Unmodifiable, order-preserving view of skill packs activated during this session. */
    public List<String> activeSkills() {
        return Collections.unmodifiableList(new ArrayList<>(activeSkills));
    }

    /** Adds a skill pack to the active set. Returns true if newly added, false if already active. */
    public boolean activateSkill(String name) {
        return activeSkills.add(name);
    }

    private void trim() {
        while (messages.size() > maxMessages) messages.remove(0);
    }
}
