package com.scisketch.render.service;

import com.scisketch.render.modal.UserPreference;
import com.scisketch.render.repository.UserPreferenceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserPreferenceServiceTest {

    private UserPreferenceRepository userPreferenceRepository;
    private UserPreferenceService userPreferenceService;

    @BeforeEach
    void setUp() {
        userPreferenceRepository = mock(UserPreferenceRepository.class);
        userPreferenceService = new UserPreferenceService(userPreferenceRepository);
    }

    @Test
    void getLanguageDefaultsToEnglishWhenNoRowExists() {
        when(userPreferenceRepository.findById("u1")).thenReturn(Optional.empty());

        assertEquals(1, userPreferenceService.getLanguage("u1"));
    }

    @Test
    void getLanguageReturnsTheStoredValue() {
        UserPreference existing = new UserPreference();
        existing.setUserId("u1");
        existing.setLanguage(2);
        when(userPreferenceRepository.findById("u1")).thenReturn(Optional.of(existing));

        assertEquals(2, userPreferenceService.getLanguage("u1"));
    }

    @Test
    void setLanguageCreatesARowWhenNoneExists() {
        when(userPreferenceRepository.findById("u1")).thenReturn(Optional.empty());
        when(userPreferenceRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        userPreferenceService.setLanguage("u1", 3);

        verify(userPreferenceRepository).save(argThat(p -> "u1".equals(p.getUserId()) && Integer.valueOf(3).equals(p.getLanguage())));
    }

    @Test
    void setLanguageUpdatesAnExistingRowInPlace() {
        UserPreference existing = new UserPreference();
        existing.setUserId("u1");
        existing.setLanguage(1);
        when(userPreferenceRepository.findById("u1")).thenReturn(Optional.of(existing));
        when(userPreferenceRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        userPreferenceService.setLanguage("u1", 2);

        assertEquals(2, existing.getLanguage());
        verify(userPreferenceRepository).save(existing);
    }

    @Test
    void setLanguageRejectsAnUnknownCode() {
        assertThrows(IllegalArgumentException.class, () -> userPreferenceService.setLanguage("u1", 99));
    }
}
