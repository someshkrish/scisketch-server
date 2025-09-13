package com.scisketch.render.service;

import com.scisketch.render.modal.Illustrations;
import com.scisketch.render.persistence.OrgContextHolder;
import com.scisketch.render.repository.IllustrationsRepository;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class IllustrationService {
    @Autowired
    private IllustrationsRepository illustrationRepository;
    @Autowired
    private EntityManager entityManager;

    @Transactional
    public List<Illustrations> getAllIllustrations() {
        Long orgId = OrgContextHolder.getOrgId();
        entityManager.createNativeQuery("SET LOCAL app.current_org_id = " + orgId)
                .executeUpdate();
        return illustrationRepository.findAll();
    }

    @Transactional
    public void addNewIllustration(String name, String description) {
        Long orgId = OrgContextHolder.getOrgId();
        entityManager.createNativeQuery("SET LOCAL app.current_org_id = " + orgId)
                .executeUpdate();

        Illustrations illustrations = new Illustrations();
            illustrations.setDescription(description);
            illustrations.setName(name);
        illustrationRepository.save(illustrations);
    }
}
