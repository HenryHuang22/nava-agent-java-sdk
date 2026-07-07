package io.nova.agent.spring.scan;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.annotation.AgentSkill;
import io.nova.agent.schema.JsonSchemaGenerator;
import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistrar;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public class SkillBeanPostProcessor implements BeanPostProcessor {
    private final ObjectMapper mapper;
    private final JsonSchemaGenerator schemaGen;
    private final List<SkillDescriptor> descriptors = new ArrayList<>();

    public SkillBeanPostProcessor(ObjectMapper mapper, JsonSchemaGenerator schemaGen) {
        this.mapper = mapper;
        this.schemaGen = schemaGen;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        Class<?> clazz = AopUtils.getTargetClass(bean);
        boolean hasSkill = false;
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.isAnnotationPresent(AgentSkill.class)) {
                hasSkill = true;
                break;
            }
        }
        if (hasSkill) {
            descriptors.addAll(SkillRegistrar.build(bean, clazz, schemaGen, mapper));
        }
        return bean;
    }

    public List<SkillDescriptor> getDescriptors() {
        return List.copyOf(descriptors);
    }
}
