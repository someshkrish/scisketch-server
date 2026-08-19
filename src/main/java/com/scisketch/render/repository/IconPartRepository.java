package com.scisketch.render.repository;

import com.scisketch.render.modal.IconPart;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface IconPartRepository extends JpaRepository<IconPart, String> {
    List<IconPart> findByIcon_IdOrderBySortOrderAsc(String iconId);

    void deleteByIcon_Id(String iconId);
}
