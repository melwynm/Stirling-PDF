package stirling.software.SPDF.config;

import java.lang.annotation.Annotation;
import java.util.Iterator;
import java.util.stream.Stream;

import org.springdoc.core.converters.ModelConverterRegistrar;
import org.springdoc.core.customizers.GlobalOperationCustomizer;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.BooleanSchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.FileSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;

import stirling.software.SPDF.config.swagger.FileResponse;
import stirling.software.common.annotations.AutoJobPostMapping;

/** Adds what the annotations declare but springdoc leaves out of the API definition. */
@Component
public class ApiDefinitionCustomizer implements GlobalOperationCustomizer {

    private static final String ASYNC_DESCRIPTION =
            "Run as a background job. The answer is then JSON with a jobId instead of the result."
                    + " Poll /api/v1/general/job/{jobId} until complete is true, then get"
                    + " /api/v1/general/job/{jobId}/result.";

    /** Goes in front of the springdoc converters, which are registered by then. */
    public ApiDefinitionCustomizer(
            ObjectProvider<ModelConverterRegistrar> springdocConverters,
            ObjectProvider<SpringDocConfigProperties> properties) {
        if (springdocConverters.getIfAvailable() != null) {
            ModelConverters.getInstance(properties.getObject().isOpenapi31())
                    .addConverter(ApiDefinitionCustomizer::describeUpload);
        }
    }

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        FileResponse file = handlerMethod.getMethodAnnotation(FileResponse.class);
        if (file != null) {
            describeFile(operation, file);
        }
        if (AnnotatedElementUtils.hasAnnotation(
                handlerMethod.getMethod(), AutoJobPostMapping.class)) {
            operation.addParametersItem(
                    new Parameter()
                            .in("query")
                            .name("async")
                            .required(false)
                            .description(ASYNC_DESCRIPTION)
                            .schema(new BooleanSchema()._default(false)));
        }
        return operation;
    }

    /** Springdoc replaces the schema of an upload field, and drops its description. */
    private static Schema<?> describeUpload(
            AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> chain) {
        Schema<?> schema = chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
        if (!(schema instanceof FileSchema)
                || schema.getDescription() != null
                || type.getCtxAnnotations() == null) {
            return schema;
        }
        Stream.<Annotation>of(type.getCtxAnnotations())
                .filter(io.swagger.v3.oas.annotations.media.Schema.class::isInstance)
                .map(io.swagger.v3.oas.annotations.media.Schema.class::cast)
                .map(io.swagger.v3.oas.annotations.media.Schema::description)
                .filter(description -> !description.isBlank())
                .findFirst()
                .ifPresent(schema::setDescription);
        return schema;
    }

    private void describeFile(Operation operation, FileResponse file) {
        Content content = new Content();
        for (String mediaType : file.value()) {
            content.addMediaType(
                    mediaType, new MediaType().schema(new StringSchema().format("binary")));
        }
        ApiResponses responses = operation.getResponses();
        responses.addApiResponse(
                "200", new ApiResponse().description(file.description()).content(content));
        if (!file.noContent().isEmpty()) {
            responses.addApiResponse("204", new ApiResponse().description(file.noContent()));
        }
    }
}
