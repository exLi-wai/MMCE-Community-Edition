package com.lw.modularmachine.registry;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Collects translations declared beside built-in content registrations. */
final class MachineLanguageCatalog {

    private final Map<String, Map<String, String>> translations = new LinkedHashMap<>();
    private final Map<String, Map<String, String>> defaults = new LinkedHashMap<>();

    synchronized void defaultTranslation(String locale, String key, String value) {
        requireLocale(locale);
        requireText(key, "translation key");
        Objects.requireNonNull(value, "value");
        defaults.computeIfAbsent(locale, ignored -> new LinkedHashMap<>()).putIfAbsent(key, value);
    }

    synchronized void declare(String locale, String key, String value) {
        requireLocale(locale);
        requireText(key, "translation key");
        Objects.requireNonNull(value, "value");
        var localeTranslations = translations.computeIfAbsent(locale, ignored -> new LinkedHashMap<>());
        String previous = localeTranslations.putIfAbsent(key, value);
        if (previous != null && !previous.equals(value)) {
            throw new IllegalStateException("Conflicting " + locale + " translation for " + key);
        }
    }

    synchronized Map<String, String> translations(String locale) {
        var entries = translations.get(locale);
        return entries == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(entries));
    }

    synchronized Map<String, String> defaults(String locale) {
        var entries = defaults.get(locale);
        return entries == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(entries));
    }

    synchronized List<String> locales() {
        Set<String> locales = new LinkedHashSet<>();
        locales.add("en_us");
        locales.add("zh_cn");
        locales.addAll(defaults.keySet());
        locales.addAll(translations.keySet());

        return List.copyOf(locales);
    }

    private static void requireText(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(label + " must not be blank");
        }
    }

    private static void requireLocale(String locale) {
        if (locale == null || !locale.matches("[a-z]{2,3}_[a-z]{2,3}(?:_[a-z0-9]{2,8})?")) {
            throw new IllegalArgumentException("Invalid language locale '" + locale + "'");
        }
    }
}
