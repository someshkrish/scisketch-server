package com.scisketch.render.service;

import com.scisketch.render.modal.ApplicationParams;
import com.scisketch.render.repository.ApplicationParamsRepository;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class ApplicationParamsService {
    @Autowired
    ApplicationParamsRepository appParamsRepo;

    @Transactional
    public Long getLastSpaceEnd() {
        String paramName = "lastSpaceEnd";
        ApplicationParams param = appParamsRepo
                .findByParamNameForUpdate(paramName)
                .orElseThrow(() -> new RuntimeException("Application param not found for lastSpaceEnd"));
        return Long.parseLong(param.getParamValue());
    }

    @Transactional
    public void updateLastSpaceEnd(long lastSpaceEnd) {
        String paramName = "lastSpaceEnd";
        ApplicationParams param = appParamsRepo
                .findByParamNameForUpdate(paramName)
                .orElseThrow(() -> new RuntimeException("Application param not found for lastSpaceEnd"));
        param.setParamValue(String.valueOf(lastSpaceEnd));
        appParamsRepo.save(param);
    }
}
