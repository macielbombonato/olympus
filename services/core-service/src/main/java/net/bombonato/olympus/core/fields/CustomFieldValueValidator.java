package net.bombonato.olympus.core.fields;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import net.bombonato.olympus.common.web.ApiException;

/** Validates custom-field definitions and the values stored against them. */
public final class CustomFieldValueValidator {

    private static final Pattern NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
    private static final Pattern NUMBER = Pattern.compile("[+-]?\\d+(\\.\\d+)?");
    private static final int MAX_OPTIONS = 100;
    private static final int MAX_OPTION_LENGTH = 200;

    private CustomFieldValueValidator() {
    }

    public static boolean needsOptions(FieldType type) {
        return type == FieldType.SELECT || type == FieldType.SELECT_MULTIPLE || type == FieldType.RADIO;
    }

    public static void validateDefinition(
            String name, String label, FieldType type, String defaultValue, List<String> options) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw ApiException.badRequest("name must start with a letter and contain only letters, digits or underscores");
        }
        if (label == null || label.isBlank() || label.length() > 255) {
            throw ApiException.badRequest("label is required");
        }
        if (type == null) {
            throw ApiException.badRequest("type is required");
        }
        List<String> clean = cleanOptions(type, options);
        if (defaultValue != null && !defaultValue.isBlank()) {
            normalize(type, clean, false, defaultValue);
        }
    }

    /**
     * @return the canonical value to store, or {@code null} when the value should be cleared
     */
    public static String normalize(FieldType type, List<String> options, boolean required, String value) {
        if (type == null) {
            throw ApiException.badRequest("type is required");
        }
        if (value == null || value.isBlank()) {
            if (required) {
                throw ApiException.badRequest("value is required");
            }
            return null;
        }
        String trimmed = value.trim();
        return switch (type) {
            case TEXT, TEXTAREA -> text(trimmed);
            case NUMBER -> number(trimmed);
            case DATE -> date(trimmed);
            case CHECKBOX -> checkbox(trimmed);
            case SELECT, RADIO -> choice(trimmed, options);
            case SELECT_MULTIPLE -> multiple(trimmed, options);
        };
    }

    public static List<String> cleanOptions(FieldType type, List<String> options) {
        boolean choice = needsOptions(type);
        if (!choice) {
            if (options != null && options.stream().anyMatch(o -> o != null && !o.isBlank())) {
                throw ApiException.badRequest("options are only allowed for SELECT, SELECT_MULTIPLE and RADIO");
            }
            return List.of();
        }
        if (options == null || options.isEmpty()) {
            throw ApiException.badRequest("options are required for " + type);
        }
        if (options.size() > MAX_OPTIONS) {
            throw ApiException.badRequest("too many options");
        }
        List<String> clean = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String option : options) {
            if (option == null || option.isBlank()) {
                throw ApiException.badRequest("options cannot be blank");
            }
            String item = option.trim();
            if (item.indexOf(',') >= 0) {
                throw ApiException.badRequest("options cannot contain a comma");
            }
            if (item.length() > MAX_OPTION_LENGTH) {
                throw ApiException.badRequest("option is too long");
            }
            if (!seen.add(item)) {
                throw ApiException.badRequest("duplicate option: " + item);
            }
            clean.add(item);
        }
        return List.copyOf(clean);
    }

    private static String text(String value) {
        if (value.indexOf('\0') >= 0) {
            throw ApiException.badRequest("value contains an illegal character");
        }
        return value;
    }

    private static String number(String value) {
        if (!NUMBER.matcher(value).matches()) {
            throw ApiException.badRequest("value must be a number");
        }
        return value;
    }

    private static String date(String value) {
        try {
            return LocalDate.parse(value).toString();
        } catch (DateTimeParseException ex) {
            throw ApiException.badRequest("value must be an ISO-8601 date (YYYY-MM-DD)");
        }
    }

    private static String checkbox(String value) {
        if ("true".equalsIgnoreCase(value)) {
            return "true";
        }
        if ("false".equalsIgnoreCase(value)) {
            return "false";
        }
        throw ApiException.badRequest("value must be true or false");
    }

    private static String choice(String value, List<String> options) {
        if (options == null || !options.contains(value)) {
            throw ApiException.badRequest("value is not one of the allowed options");
        }
        return value;
    }

    private static String multiple(String value, List<String> options) {
        if (options == null || options.isEmpty()) {
            throw ApiException.badRequest("options are required for SELECT_MULTIPLE");
        }
        String[] parts = value.split(",", -1);
        List<String> chosen = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String part : parts) {
            String item = part.trim();
            if (item.isEmpty()) {
                throw ApiException.badRequest("SELECT_MULTIPLE value contains an empty entry");
            }
            if (!options.contains(item)) {
                throw ApiException.badRequest("value is not one of the allowed options");
            }
            if (!seen.add(item)) {
                throw ApiException.badRequest("duplicate selected option: " + item);
            }
            chosen.add(item);
        }
        return String.join(",", chosen);
    }
}
