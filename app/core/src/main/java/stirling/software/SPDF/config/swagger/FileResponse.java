package stirling.software.SPDF.config.swagger;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Documents the file that an operation returns, for operations whose result is not covered by a
 * more specific response annotation. Applied by {@link
 * stirling.software.SPDF.config.ApiDefinitionCustomizer}.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface FileResponse {

    /** Content types the server sends, exactly as they appear in the response header. */
    String[] value() default "application/octet-stream";

    /** What the file is. */
    String description();

    /** When the operation answers 204 without a file, or empty if it never does. */
    String noContent() default "";
}
