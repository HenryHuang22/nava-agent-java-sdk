package io.nova.agent.skill;

public class SkillDeniedException extends RuntimeException {
    public SkillDeniedException(String reason) { super(reason); }
}
