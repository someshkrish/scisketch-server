package com.scisketch.render.repository;

import com.scisketch.render.modal.IconTag;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface IconTagRepository extends JpaRepository<IconTag, String> {
    List<IconTag> findByIcon_Id(String iconId);

    void deleteByIcon_Id(String iconId);
}
