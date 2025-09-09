package com.scisketch.render.service;

import com.scisketch.render.modal.DataSpaceRanges;
import com.scisketch.render.modal.Organizations;
import com.scisketch.render.repository.DataSpaceRangesRepository;
import com.scisketch.render.repository.IllustrationsRepository;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class DataSpaceRangesService {
    private static final long BLOCK_SIZE = 10_000_000L;

    @Autowired
    private DataSpaceRangesRepository dataSpaceRangesRepo;

    @Autowired
    private ApplicationParamsService applicationParamsService;  // For getting/updating lastSpaceEnd

    @Transactional
    public void generateSpaceRangeForNewOrg(Organizations org) {
        Optional<DataSpaceRanges> activeRange = dataSpaceRangesRepo
                .findActiveRangeByOrgIdForUpdate(org);

        if(activeRange.isEmpty()) {
            long lastSpaceEnd = applicationParamsService.getLastSpaceEnd();
            long newSpaceEnd = lastSpaceEnd + BLOCK_SIZE;

            // Update lastSpaceEnd param
            applicationParamsService.updateLastSpaceEnd(newSpaceEnd);

            // Create new active range
            DataSpaceRanges newRange = new DataSpaceRanges();
            newRange.setOrgId(org);
            newRange.setSpaceStartId(newSpaceEnd - BLOCK_SIZE + 1);
            newRange.setSpaceEndId(newSpaceEnd);
            newRange.setCurrentId(newSpaceEnd - BLOCK_SIZE + 1);
            newRange.setActive(true);

            dataSpaceRangesRepo.save(newRange);
        }
    }

    @Transactional
    public Long generateIdForOrg(Organizations org) {
        DataSpaceRanges activeRange = dataSpaceRangesRepo
                .findActiveRangeByOrgIdForUpdate(org)
                .orElseThrow(() -> new RuntimeException("No active space range found for orgId: " + org.getOrgId()));

        long newId = activeRange.getCurrentId() + 1;

        if (newId >= activeRange.getSpaceEndId()) {
            // Allocate new block
            long lastSpaceEnd = applicationParamsService.getLastSpaceEnd();
            long newSpaceEnd = lastSpaceEnd + BLOCK_SIZE;

            // Update lastSpaceEnd param
            applicationParamsService.updateLastSpaceEnd(newSpaceEnd);

            // Deactivate current range
            activeRange.setActive(false);
            dataSpaceRangesRepo.save(activeRange);

            // Create new active range
            DataSpaceRanges newRange = new DataSpaceRanges();
            newRange.setOrgId(org);
            newRange.setSpaceStartId(newSpaceEnd - BLOCK_SIZE + 1);
            newRange.setSpaceEndId(newSpaceEnd);
            newRange.setCurrentId(newSpaceEnd - BLOCK_SIZE + 1);
            newRange.setActive(true);

            dataSpaceRangesRepo.save(newRange);

            return newRange.getCurrentId();
        } else {
            // Simply increment currentId in the active range
            activeRange.setCurrentId(newId);
            dataSpaceRangesRepo.save(activeRange);

            return newId;
        }
    }
}
