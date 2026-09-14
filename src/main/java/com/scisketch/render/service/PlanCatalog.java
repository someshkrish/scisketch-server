package com.scisketch.render.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * Static plan catalog loaded once from {@code plans.json} at startup — see
 * {@link PlanDefinition} for why this replaced the old {@code plans} DB table.
 */
@Component
public class PlanCatalog {
    private static final Logger LOGGER = Logger.getLogger(PlanCatalog.class.getName());

    private final Map<String, PlanDefinition> plansByCode = new LinkedHashMap<>();

    @PostConstruct
    void load() {
        try (InputStream is = new ClassPathResource("plans.json").getInputStream()) {
            List<PlanDefinition> plans = new ObjectMapper().readValue(is,
                    new com.fasterxml.jackson.core.type.TypeReference<List<PlanDefinition>>() {
                    });
            for (PlanDefinition plan : plans) {
                plansByCode.put(plan.code(), plan);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Unable to load plans.json", e);
        }
    }

    public Optional<PlanDefinition> find(String code) {
        return Optional.ofNullable(plansByCode.get(code));
    }

    public List<PlanDefinition> listAll() {
        return List.copyOf(plansByCode.values());
    }
}
