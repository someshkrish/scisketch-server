package com.scisketch.render.configuration;

import com.scisketch.render.filter.OrgIdFilter;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class FilterConfig {
    @Bean
    public FilterRegistrationBean<OrgIdFilter> orgIdFilterRegistration(OrgIdFilter orgIdFilter) {
        FilterRegistrationBean<OrgIdFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(orgIdFilter);
        registration.addUrlPatterns("/*");   // Apply to all
        registration.setOrder(1);
        return registration;
    }
}
