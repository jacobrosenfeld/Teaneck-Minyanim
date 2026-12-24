package com.tbdev.teaneckminyanim.controllers;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bootstrap 4 loads after design-system.css on admin pages and defines the same variant class names.
 * A bare .btn-secondary or .badge-success rule there is silently overridden, so each one must be
 * scoped to its component, e.g. .btn-modern.btn-secondary.
 */
class AdminDesignSystemCascadeTest {

    private static final Path DESIGN_SYSTEM =
            Path.of("src/main/resources/static/admin/design-system.css");

    private static final Pattern BOOTSTRAP_NAME = Pattern.compile(
            "\\.(btn|badge|alert)-(primary|secondary|success|danger|warning|info|sm|lg)(?![\\w-])");

    @Test
    void variantsSharedWithBootstrapAreScopedToTheirComponent() throws Exception {
        String css = Files.readString(DESIGN_SYSTEM).replaceAll("(?s)/\\*.*?\\*/", "");
        List<String> unscoped = new ArrayList<>();
        int checked = 0;

        Matcher rules = Pattern.compile("([^{}]+)\\{").matcher(css);
        while (rules.find()) {
            for (String selector : rules.group(1).split(",")) {
                Matcher variant = BOOTSTRAP_NAME.matcher(selector);
                while (variant.find()) {
                    checked++;
                    if (!selector.contains("." + variant.group(1) + "-modern.")) {
                        unscoped.add(selector.trim());
                    }
                }
            }
        }

        assertTrue(checked > 0, "No variant rules found in " + DESIGN_SYSTEM);
        assertTrue(unscoped.isEmpty(), "Bootstrap overrides these rules, scope them: " + unscoped);
    }
}
