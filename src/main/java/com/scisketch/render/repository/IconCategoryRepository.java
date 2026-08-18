package com.scisketch.render.repository;

import com.scisketch.render.modal.IconCategory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface IconCategoryRepository extends JpaRepository<IconCategory, String> {
    List<IconCategory> findAllByOrderBySortOrderAsc();
}
