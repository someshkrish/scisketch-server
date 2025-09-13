package com.scisketch.render.persistence;

import com.scisketch.render.modal.DataSpaceRanges;
import com.scisketch.render.repository.DataSpaceRangesRepository;
import com.scisketch.render.repository.OrganizationsRepository;
import com.scisketch.render.service.ApplicationParamsService;
import com.scisketch.render.util.BeanUtil;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.id.IdentifierGenerator;


public class DynamicIdGenerator implements IdentifierGenerator {
    private static final long BLOCK_SIZE = 10_000_000L;

    @Override
    public Object generate(SharedSessionContractImplementor session, Object object ) {
        try {
            Long orgId = OrgContextHolder.getOrgId();
            DataSpaceRangesRepository dataSpaceRangesRepo = BeanUtil.getBean(DataSpaceRangesRepository.class);
            ApplicationParamsService applicationParamsService = BeanUtil.getBean(ApplicationParamsService.class);
            OrganizationsRepository organizationsRepository = BeanUtil.getBean(OrganizationsRepository.class);

            DataSpaceRanges activeRange = dataSpaceRangesRepo
                    .findActiveRangeByOrgIdForUpdate(organizationsRepository.findByOrgId(orgId))
                    .orElseThrow(() -> new RuntimeException("No active space range found for orgId: " + orgId));

            long newId = activeRange.getCurrentId() + 1;

            if (newId > activeRange.getSpaceEndId()) {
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
                newRange.setOrgId(organizationsRepository.findByOrgId(orgId)); // todo: get the object from thread local and assign here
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
        } catch (Exception e) {
            throw new RuntimeException("Failed to generate custom ID", e);
        }
    }
}
