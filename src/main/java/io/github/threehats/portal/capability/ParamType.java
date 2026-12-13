package io.github.threehats.portal.capability;

/**
 * JSON Schema primitive type of a capability parameter.
 *
 * <p>The relay's OpenAPI document only uses {@code string}, {@code boolean},
 * {@code number}, {@code array} and {@code object}. {@link #INTEGER} is here
 * because the JSON Schema type set has it and a future spec revision may use
 * it; nothing else in this package treats it as special.
 */
public enum ParamType {
    STRING,
    INTEGER,
    NUMBER,
    BOOLEAN,
    ARRAY,
    OBJECT;

    /** True when the value is a JSON scalar, so one text or select input holds it. */
    public boolean isScalar() {
        return this != ARRAY && this != OBJECT;
    }
}
