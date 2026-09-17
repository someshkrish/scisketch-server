package com.scisketch.render.service;

import com.scisketch.render.modal.Language;
import com.scisketch.render.modal.UserPreference;
import com.scisketch.render.repository.UserPreferenceRepository;
import org.springframework.stereotype.Service;

/**
 * The signed-in user's persisted UI preferences -- today just {@code language}, read
 * by the client on every page load (I18nContext.jsx) so a language choice follows the
 * account across devices/browsers instead of living only in one browser's localStorage.
 */
@Service
public class UserPreferenceService {

    private final UserPreferenceRepository userPreferenceRepository;

    public UserPreferenceService(UserPreferenceRepository userPreferenceRepository) {
        this.userPreferenceRepository = userPreferenceRepository;
    }

    /** No row yet means the user has never set a preference -- English, same default
     * the client itself falls back to when nothing is stored anywhere. */
    public int getLanguage(String userId) {
        return userPreferenceRepository.findById(userId)
                .map(UserPreference::getLanguage)
                .orElse(Language.ENGLISH.getCode());
    }

    public void setLanguage(String userId, int languageCode) {
        if (!Language.isValidCode(languageCode)) {
            throw new IllegalArgumentException("Unknown language code: " + languageCode);
        }
        UserPreference preference = userPreferenceRepository.findById(userId)
                .orElseGet(() -> {
                    UserPreference p = new UserPreference();
                    p.setUserId(userId);
                    return p;
                });
        preference.setLanguage(languageCode);
        userPreferenceRepository.save(preference);
    }
}
