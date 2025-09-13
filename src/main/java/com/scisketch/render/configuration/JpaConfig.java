package com.scisketch.render.configuration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

@Configuration
public class JpaConfig {

    @Value("${app.db-init-mode:warm}")
    private String dbInitMode;

    @Bean
    public HibernatePropertiesCustomizer hibernatePropertiesCustomizer() {
        return (Map<String, Object> hibernateProps) -> {
            switch (dbInitMode.toLowerCase()) {
                case "cold" -> hibernateProps.put("hibernate.hbm2ddl.auto", "create");
                case "warm" -> hibernateProps.put("hibernate.hbm2ddl.auto", "update");
                case "validate" -> hibernateProps.put("hibernate.hbm2ddl.auto", "validate");
                default -> hibernateProps.put("hibernate.hbm2ddl.auto", "none");
            }
        };
    }
}
