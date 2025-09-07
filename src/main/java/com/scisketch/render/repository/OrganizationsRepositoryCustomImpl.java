package com.scisketch.render.repository;

import com.scisketch.render.modal.Organizations;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

import java.util.List;

public class OrganizationsRepositoryCustomImpl implements OrganizationsRepositoryCustom {
    @PersistenceContext
    EntityManager entityManager;

    @Override
    public List<String> getAccountsWithName(String prefix) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<String> query = cb.createQuery(String.class);

        Root<Organizations> accountRoot = query.from(Organizations.class);
        query.select(accountRoot.get("uname")); // Select only the username column

        Predicate startsWith = cb.like(accountRoot.get("uname"), prefix + "%");
        query.where(startsWith);

        return entityManager.createQuery(query).getResultList();
    }
}
