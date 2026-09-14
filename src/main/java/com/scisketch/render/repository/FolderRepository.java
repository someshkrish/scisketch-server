package com.scisketch.render.repository;

import com.scisketch.render.modal.Folder;
import com.scisketch.render.modal.Users;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface FolderRepository extends JpaRepository<Folder, String> {
    List<Folder> findByOwnerOrderByUpdatedAtDesc(Users owner);

    /** "My files" folder tree, scoped to the active workspace -- a folder created
     * while acting as a different org doesn't show up here until you switch back. */
    List<Folder> findByOwnerAndOrg_IdOrderByUpdatedAtDesc(Users owner, String orgId);

    /** One level of children for a set of parent folders -- used to walk a shared
     * folder's descendants breadth-first. See AccessControlService.listSharedWithMe. */
    List<Folder> findByParentFolder_IdIn(Collection<String> parentFolderIds);
}
