package com.scisketch.render.service;

import com.scisketch.render.modal.ApplicationParams;
import com.scisketch.render.repository.ApplicationParamsRepository;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class ApplicationParamsService {
    private final String paramName = "lastSpaceEnd";
    @Autowired
    ApplicationParamsRepository appParamsRepo;

    @Transactional
    public Long getLastSpaceEnd() {
        ApplicationParams param = appParamsRepo
                .findByParamNameForUpdate(paramName)
                .orElseThrow(() -> new RuntimeException("Application param not found for lastSpaceEnd"));
        return Long.parseLong(param.getParamValue());
    }

    @Transactional
    public void updateLastSpaceEnd(long lastSpaceEnd) {
        Optional<ApplicationParams> param = appParamsRepo
                .findByParamNameForUpdate(paramName);
        if(param.isPresent()) {
            ApplicationParams appParam = param.get();
            appParam.setParamValue(String.valueOf(lastSpaceEnd));
            appParamsRepo.save(appParam);
        } else {
            ApplicationParams newAppParam= new ApplicationParams();
            newAppParam.setParamName(paramName);
            newAppParam.setParamValue(String.valueOf(lastSpaceEnd));
            appParamsRepo.save(newAppParam);
        }
    }
}
