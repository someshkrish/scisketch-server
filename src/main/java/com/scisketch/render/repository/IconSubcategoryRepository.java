package com.scisketch.render.repository;

import com.scisketch.render.modal.IconSubcategory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface IconSubcategoryRepository extends JpaRepository<IconSubcategory, String> {
    List<IconSubcategory> findAllByOrderByCategorySlugAscSortOrderAsc();
}
