package com.scisketch.render.service;

import com.scisketch.render.modal.Sketch;
import com.scisketch.render.repository.SketchRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import java.util.logging.Logger;

/**
 * One-off backfill of {@code sketch_file_refs} for sketches saved before the table existed.
 * Without it, an old shared sketch only gets its reference list on its next save.
 *
 * <p>Opt-in: runs at startup only when {@code app.file-refs.backfill-on-startup=true}
 * (default false, so normal boots are unaffected). Sketches are processed in pages of
 * {@value #PAGE_SIZE}, one transaction per sketch, so a failure on one sketch is logged and
 * never aborts the rest. Idempotent — running it again only diffs and writes nothing new.
 * Turn the property back off after one successful run.</p>
 */
@Component
@ConditionalOnProperty(name = "app.file-refs.backfill-on-startup", havingValue = "true")
public class SketchFileRefBackfill implements ApplicationRunner {

    private static final Logger LOGGER = Logger.getLogger(SketchFileRefBackfill.class.getName());
    static final int PAGE_SIZE = 50;

    private final SketchRepository sketchRepository;
    private final SketchFileRefService sketchFileRefService;

    public SketchFileRefBackfill(SketchRepository sketchRepository, SketchFileRefService sketchFileRefService) {
        this.sketchRepository = sketchRepository;
        this.sketchFileRefService = sketchFileRefService;
    }

    @Override
    public void run(ApplicationArguments args) {
        int page = 0;
        int sketches = 0;
        int added = 0;
        Page<Sketch> batch;
        do {
            batch = sketchRepository.findAll(PageRequest.of(page++, PAGE_SIZE, Sort.by("createdAt")));
            for (Sketch sketch : batch.getContent()) {
                SketchFileRefService.SyncResult result = sketchFileRefService.backfillSketch(sketch);
                sketches++;
                if (result != null) {
                    added += result.added();
                }
            }
            LOGGER.info("File-ref backfill: " + sketches + " sketches processed, " + added + " references added");
        } while (batch.hasNext());
        LOGGER.info("File-ref backfill finished: " + sketches + " sketches, " + added + " references added");
    }
}
