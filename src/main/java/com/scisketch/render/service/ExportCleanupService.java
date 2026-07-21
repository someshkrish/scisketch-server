package com.scisketch.render.service;

import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.repository.ExportJobRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.logging.Logger;

/**
 * Deletes completed exports from the download bucket once they've had time to be
 * downloaded, so results don't sit in S3 indefinitely. The presigned URL handed to
 * the client (S3Service.generatePresignedDownloadUrl) expires after 15 minutes and
 * is re-minted on every status poll while the file exists, so a 30-minute cutoff is
 * comfortably past both the URL's own expiry and any realistic download time for
 * these file sizes (single-sketch PDFs/PPTX/CSVs) before the object disappears.
 */
@Service
public class ExportCleanupService {
    private static final Logger LOGGER = Logger.getLogger(ExportCleanupService.class.getName());
    private static final int EXPIRY_MINUTES = 30;

    private final ExportJobRepository exportJobRepository;
    private final FileService fileService;

    public ExportCleanupService(ExportJobRepository exportJobRepository, FileService fileService) {
        this.exportJobRepository = exportJobRepository;
        this.fileService = fileService;
    }

    @Scheduled(fixedDelay = 5 * 60 * 1000)
    public void cleanupExpiredExports() {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(EXPIRY_MINUTES);
        List<ExportJob> stale = exportJobRepository
                .findByStatusAndResultFileIsNotNullAndCompletedAtBefore("COMPLETED", cutoff);

        for (ExportJob job : stale) {
            fileService.delete(job.getResultFile().getId());
            job.setResultFile(null);
            job.setStatus("EXPIRED");
            exportJobRepository.save(job);
        }

        if (!stale.isEmpty()) {
            LOGGER.info("Cleaned up " + stale.size() + " expired export job(s)");
        }
    }
}
