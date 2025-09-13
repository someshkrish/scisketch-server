package com.scisketch.render.filter;

import com.scisketch.render.persistence.OrgContextHolder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.sql.DataSource;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

@Component
public class OrgIdFilter extends OncePerRequestFilter {
    private static final Logger LOGGER = Logger.getLogger(OrgIdFilter.class.getName());

    @Autowired
    private DataSource dataSource;

    private static final List<String> EXCLUDED_URLS = new ArrayList<>();

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) throws ServletException {
        String path = request.getRequestURI();
        return EXCLUDED_URLS.contains(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain)
            throws ServletException, IOException {
        LOGGER.log(Level.INFO, "Inside org id filter...");

        // Get orgId from header
        String orgIdHeader = ((HttpServletRequest) request).getHeader("X-Org-Id");

        try {
            if (orgIdHeader != null && !orgIdHeader.isEmpty()) {
                Long orgId = Long.parseLong(orgIdHeader);
                LOGGER.log(Level.INFO, "Setting org id: {0}", orgId);
                OrgContextHolder.setOrgId(orgId);
            }

            // Proceed with the filter chain
            chain.doFilter(request, response);
        } finally {
            // Clear context after request to avoid leaking orgId to other threads
            OrgContextHolder.clear();
        }
    }
}
