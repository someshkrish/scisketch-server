package com.scisketch.render.util;

import com.scisketch.render.modal.Illustrations;
import com.scisketch.render.modal.Organizations;
import com.scisketch.render.repository.ApplicationParamsRepository;
import com.scisketch.render.repository.DataSpaceRangesRepository;
import com.scisketch.render.repository.IllustrationsRepository;
import com.scisketch.render.repository.OrganizationsRepository;
import com.scisketch.render.service.ApplicationParamsService;
import com.scisketch.render.service.DataSpaceRangesService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import org.hibernate.query.Query;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

@Component
public class RlsPolicyConfigurer {
    private static final Logger LOGGER = Logger.getLogger(RlsPolicyConfigurer.class.getName());

    @Autowired
    private DataSource dataSource;
    @Autowired
    private OrganizationsRepository orgRepos;
    @Autowired
    private DataSpaceRangesService dsService;
    @Autowired
    private ApplicationParamsService appParamsService;
    @Autowired
    private IllustrationsRepository illustrationRep;

    @PersistenceContext
    private EntityManager entityManager;

    @EventListener(ApplicationReadyEvent.class)
    public void applyRlsPolicies() {
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement()) {
            LOGGER.log(Level.INFO, "Executing RLS policy configurer.");

            String rlsScript = loadRlsScript();  // Load your script from file or hardcode here

            stmt.execute(rlsScript);

        } catch (SQLException e) {
            throw new RuntimeException("Failed to apply RLS policies at startup", e);
        }

        try {
            LOGGER.log(Level.INFO, "Executing prepopulation code for demo product");
//            String userMailID = "somesh4653@gmail.com";
//
//            CriteriaBuilder cb = entityManager.getCriteriaBuilder();
//            CriteriaQuery<Organizations> query = cb.createQuery(Organizations.class);
//            Root<Organizations> root = query.from(Organizations.class);
//
//            query.select(root)
//                    .where(cb.equal(root.get("emailId"), userMailID));
//            List<Organizations> result = entityManager.createQuery(query).getResultList();
//            LOGGER.log(Level.INFO, "result set: {0}", new Object[]{result.toString()});


//            appParamsService.updateLastSpaceEnd(9_999_999L);
//            if(result.isEmpty()) {
//                Organizations newOrg = new Organizations();
//                newOrg.setEmailId(userMailID);
//                newOrg.setUname("DragMos");
//                orgRepos.save(newOrg);
//            }
//            dsService.generateSpaceRangeForNewOrg(orgRepos.findByUname("DragMos").getFirst());

//            Illustrations illustrations = new Illustrations();
//            illustrations.setDescription("My Second Illustration");
//            illustrations.setName("Dragon");
//            illustrationRep.save(illustrations);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Exception while populating demo data: {0}", e.getMessage());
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

