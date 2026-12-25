package com.impulsecourt.controller;

import com.impulsecourt.preset.PresetCatalog;
import com.impulsecourt.preset.PresetCatalog.ScenarioPreset;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/api/presets")
public class PresetController {

    private final PresetCatalog presetCatalog;

    public PresetController(PresetCatalog presetCatalog) {
        this.presetCatalog = presetCatalog;
    }

    @GetMapping
    public List<ScenarioPreset> getAllPresets() {
        return presetCatalog.listAll();
    }

    @GetMapping("/{presetId}")
    public ScenarioPreset getPresetById(@PathVariable String presetId) {
        return presetCatalog.findById(presetId)
                .orElseThrow(() -> new NoSuchElementException("Preset not found: " + presetId));
    }
}
