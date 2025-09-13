package com.scisketch.render.util;

import com.scisketch.render.modal.Organizations;
import com.scisketch.render.persistence.OrgContextHolder;
import com.scisketch.render.repository.OrganizationsRepository;
import com.scisketch.render.service.DataSpaceRangesService;
import com.scisketch.render.service.IllustrationService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

@Component
public class TestDataPopulator {
    private static final Logger LOGGER = Logger.getLogger(TestDataPopulator.class.getName());

    @Autowired
    private OrganizationsRepository orgRepos;
    @Autowired
    private DataSpaceRangesService dsService;
    @Autowired
    private IllustrationService illustrationService;

    @PersistenceContext
    private EntityManager entityManager;

    @EventListener(ApplicationReadyEvent.class)
    public void populateDummyData() {
        try {
            LOGGER.log(Level.INFO, "Executing prepopulation code for demo product");
            String userMailID = "somesh@google.com";
            String userId = "DragMos";

            CriteriaBuilder cb = entityManager.getCriteriaBuilder();
            CriteriaQuery<Organizations> query = cb.createQuery(Organizations.class);
            Root<Organizations> root = query.from(Organizations.class);

            query.select(root)
                    .where(cb.equal(root.get("emailId"), userMailID));
            List<Organizations> result = entityManager.createQuery(query).getResultList();
            LOGGER.log(Level.INFO, "result set: {0}", new Object[]{result.toString()});


            if(result.isEmpty()) {
                Organizations newOrg = new Organizations();
                newOrg.setEmailId(userMailID);
                newOrg.setUname(userId);
                orgRepos.save(newOrg);
                dsService.generateSpaceRangeForNewOrg(orgRepos.findByUname(userId).getFirst());
            }

//            OrgContextHolder.setOrgId(orgRepos.findByUname(userId).getFirst().getOrgId());
//            illustrationService.addNewIllustration("nth illustraton", "My nth illustration");
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Exception while populating demo data: {0}", e.getMessage());
        }
    }
}

