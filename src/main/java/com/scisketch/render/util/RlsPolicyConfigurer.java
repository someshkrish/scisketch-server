package com.scisketch.render.util;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

@Component
public class RlsPolicyConfigurer {

    @Autowired
    private DataSource dataSource;

    @PostConstruct
    public void applyRlsPolicies() {
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement()) {

            String rlsScript = loadRlsScript();  // Load your script from file or hardcode here

            stmt.execute(rlsScript);

        } catch (SQLException e) {
            throw new RuntimeException("Failed to apply RLS policies at startup", e);
        }
    }

    private String loadRlsScript() {
        // Read the same DO $$ ... END $$ block from a file or hardcode here
        return """
                DO $$
                       DECLARE
                           tbl record;
                           skip_tables text[] := ARRAY['application_params', 'data_space_ranges', 'organizations'];
                           range_expr text;
                       BEGIN
      
                           FOR tbl IN
                               SELECT
                                   kcu.table_name,
                                   kcu.column_name AS pk_column
                               FROM information_schema.table_constraints tc
                               JOIN information_schema.key_column_usage kcu
                                 ON tc.constraint_name = kcu.constraint_name
                                AND tc.table_schema = kcu.table_schema
                               WHERE tc.constraint_type = 'PRIMARY KEY'
                                 AND tc.table_schema = 'public'
                                 AND kcu.table_name <> ALL (skip_tables)
                               GROUP BY kcu.table_name, kcu.column_name
                               HAVING count(kcu.column_name) = 1
                           LOOP
                               range_expr := format('(
                                   EXISTS (
                                       SELECT 1 FROM data_space_ranges r
                                       WHERE r.org_id = current_setting(''app.current_org_id'', true)::BIGINT
                                         AND %I BETWEEN r.space_start_id AND r.space_end_id
                                   )
                                   OR %I BETWEEN 0 AND 999999
                               )', tbl.pk_column, tbl.pk_column);
        
                               EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY;', tbl.table_name);
        
                               EXECUTE format('DROP POLICY IF EXISTS %I_block_policy ON %I;', tbl.table_name, tbl.table_name);
                               EXECUTE format('DROP POLICY IF EXISTS %I_block_insert_policy ON %I;', tbl.table_name, tbl.table_name);
        
                               EXECUTE format(
                                   'CREATE POLICY %I ON %I USING (%s)',
                                   tbl.table_name || '_block_policy',
                                   tbl.table_name,
                                   range_expr
                               );
        
                               EXECUTE format(
                                   'CREATE POLICY %I ON %I FOR INSERT WITH CHECK (%s)',
                                   tbl.table_name || '_block_insert_policy',
                                   tbl.table_name,
                                   range_expr
                               );
       
                           END LOOP;
                       END$$;
        """;
    }
}

