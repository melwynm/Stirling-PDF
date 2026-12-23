package stirling.software.SPDF.model.signing;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class SigningField {

    @Schema(description = "ID of the field, used in fieldValues. Generated when empty")
    private String id;

    @Schema(
            description =
                    "ID of the recipient who fills in the field. May be empty when only one recipient has to act")
    private String recipientId;

    @Schema(description = "Name of the field")
    private String name;

    @Schema(description = "Label shown to the recipient")
    private String label;

    @Schema(description = "Kind of field")
    private Type type = Type.SIGNATURE;

    @Schema(description = "The page, starting at 0")
    private int pageIndex;

    @Schema(description = "Position on the page")
    private NormalizedBounds bounds = new NormalizedBounds();

    @Schema(description = "Whether the recipient must fill it in")
    private boolean required = true;

    @Schema(description = "Whether the recipient can only read it")
    private boolean readOnly;

    @Schema(description = "Hint shown while the field is empty")
    private String placeholder;

    @Schema(description = "Value the field starts with")
    private String defaultValue;

    @Schema(description = "Current value")
    private String value;

    @Schema(description = "When the recipient filled it in; set by the server")
    private Instant completedAt;

    @Schema(description = "Choices for radio and dropdown fields")
    private List<String> options = new ArrayList<>();

    @Schema(description = "Your own key and value pairs, stored with the field")
    private Map<String, String> metadata = new LinkedHashMap<>();

    public SigningField(SigningField source) {
        id = source.id;
        recipientId = source.recipientId;
        name = source.name;
        label = source.label;
        type = source.type;
        pageIndex = source.pageIndex;
        bounds = source.bounds == null ? null : new NormalizedBounds(source.bounds);
        required = source.required;
        readOnly = source.readOnly;
        placeholder = source.placeholder;
        defaultValue = source.defaultValue;
        value = source.value;
        completedAt = source.completedAt;
        options = source.options == null ? new ArrayList<>() : new ArrayList<>(source.options);
        metadata =
                source.metadata == null
                        ? new LinkedHashMap<>()
                        : new LinkedHashMap<>(source.metadata);
    }

    public enum Type {
        SIGNATURE("signature"),
        INITIALS("initials"),
        NAME("name"),
        EMAIL("email"),
        DATE_SIGNED("dateSigned"),
        TEXT("text"),
        CHECKBOX("checkbox"),
        RADIO("radio"),
        DROPDOWN("dropdown");

        private final String value;

        Type(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }

        @JsonCreator
        public static Type fromValue(String value) {
            if (value == null || value.isBlank()) {
                return SIGNATURE;
            }
            String normalized = value.trim().toLowerCase(Locale.ROOT);
            for (Type type : values()) {
                if (type.value.toLowerCase(Locale.ROOT).equals(normalized)) {
                    return type;
                }
            }
            throw new IllegalArgumentException("Unknown signing field type: " + value);
        }
    }

    /** Fractions of the crop box from its top left corner, ignoring the page's rotation. */
    @Data
    @NoArgsConstructor
    public static class NormalizedBounds {
        private static final double EDGE_EPSILON = 0.000000001d;

        private double x;
        private double y;
        private double width;
        private double height;

        public NormalizedBounds(NormalizedBounds source) {
            x = source.x;
            y = source.y;
            width = source.width;
            height = source.height;
        }

        /** The same box measured on the page after it is turned clockwise by the given degrees. */
        public NormalizedBounds rotated(int degrees) {
            NormalizedBounds turned = new NormalizedBounds(this);
            switch (Math.floorMod(degrees, 360)) {
                case 90 -> {
                    turned.x = 1 - y - height;
                    turned.y = x;
                    turned.width = height;
                    turned.height = width;
                }
                case 180 -> {
                    turned.x = 1 - x - width;
                    turned.y = 1 - y - height;
                }
                case 270 -> {
                    turned.x = y;
                    turned.y = 1 - x - width;
                    turned.width = height;
                    turned.height = width;
                }
                default -> {}
            }
            return turned;
        }

        public boolean isWithinPage() {
            return Double.isFinite(x)
                    && Double.isFinite(y)
                    && Double.isFinite(width)
                    && Double.isFinite(height)
                    && x >= 0
                    && y >= 0
                    && width > 0
                    && height > 0
                    && x + width <= 1 + EDGE_EPSILON
                    && y + height <= 1 + EDGE_EPSILON;
        }
    }
}
