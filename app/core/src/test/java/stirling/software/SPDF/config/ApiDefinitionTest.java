package stirling.software.SPDF.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springdoc.core.converters.ModelConverterRegistrar;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;

import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponses;

import stirling.software.SPDF.config.swagger.FileResponse;
import stirling.software.SPDF.model.api.general.PosterPdfRequest;
import stirling.software.common.annotations.AutoJobPostMapping;

class ApiDefinitionTest {

    static class Sample {
        @AutoJobPostMapping("/csv")
        @FileResponse(
                value = {"text/csv", "application/zip"},
                description = "The tables",
                noContent = "No tables were found")
        public void csv() {}

        public void plain() {}
    }

    @Test
    void describesFileResponsesAndBackgroundJobs() throws Exception {
        Operation operation = customize("csv");

        assertEquals(1, operation.getParameters().size());
        assertEquals("async", operation.getParameters().get(0).getName());
        assertFalse(operation.getParameters().get(0).getRequired());
        assertEquals("The tables", operation.getResponses().get("200").getDescription());
        assertEquals(
                List.of("text/csv", "application/zip"),
                List.copyOf(operation.getResponses().get("200").getContent().keySet()));
        assertNull(operation.getResponses().get("204").getContent());
    }

    @Test
    void leavesOtherOperationsAlone() throws Exception {
        Operation operation = customize("plain");

        assertNull(operation.getParameters());
        assertTrue(operation.getResponses().isEmpty());
    }

    @Test
    void posterFactorsAreListedOnceUnderTheNamesThatWork() {
        Schema<?> schema =
                ModelConverters.getInstance().read(PosterPdfRequest.class).get("PosterPdfRequest");

        assertTrue(schema.getProperties().containsKey("xFactor"));
        assertTrue(schema.getProperties().containsKey("yFactor"));
        assertFalse(schema.getProperties().containsKey("xfactor"));
        assertFalse(schema.getProperties().containsKey("yfactor"));
    }

    @Test
    void everyOperationSaysWhatItNeedsAndReturns() throws Exception {
        List<String> missing = new ArrayList<>();
        int operations = 0;
        for (Class<?> controller : controllers()) {
            for (Method method : controller.getDeclaredMethods()) {
                if (!AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class)
                        || AnnotatedElementUtils.hasAnnotation(method, Hidden.class)) {
                    continue;
                }
                operations++;
                String name = controller.getSimpleName() + "." + method.getName();
                var operation = method.getAnnotation(io.swagger.v3.oas.annotations.Operation.class);
                if (operation == null || operation.description().isBlank()) {
                    missing.add(name + ": description");
                }
                for (java.lang.reflect.Parameter parameter : method.getParameters()) {
                    var described =
                            parameter.getAnnotation(io.swagger.v3.oas.annotations.Parameter.class);
                    if (isInput(parameter)
                            && (described == null || described.description().isBlank())) {
                        missing.add(name + ": parameter " + parameter.getType().getSimpleName());
                    }
                }
                if (isUntyped(method) && !declaresResponse(method)) {
                    missing.add(name + ": response");
                }
            }
        }

        assertTrue(operations > 100, "Only found " + operations + " operations");
        assertEquals(List.of(), missing);
    }

    private static Operation customize(String method) throws Exception {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("registrar", mock(ModelConverterRegistrar.class));
        beans.addBean("properties", new SpringDocConfigProperties());
        return new ApiDefinitionCustomizer(
                        beans.getBeanProvider(ModelConverterRegistrar.class),
                        beans.getBeanProvider(SpringDocConfigProperties.class))
                .customize(
                        new Operation().responses(new ApiResponses()),
                        new HandlerMethod(new Sample(), Sample.class.getMethod(method)));
    }

    private static List<Class<?>> controllers() throws ClassNotFoundException {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        List<Class<?>> controllers = new ArrayList<>();
        for (String root : List.of("stirling.software.SPDF", "stirling.software.common")) {
            for (var candidate : scanner.findCandidateComponents(root)) {
                Class<?> controller = Class.forName(candidate.getBeanClassName());
                if (!AnnotatedElementUtils.hasAnnotation(controller, Hidden.class)) {
                    controllers.add(controller);
                }
            }
        }
        return controllers;
    }

    private static boolean isInput(java.lang.reflect.Parameter parameter) {
        return parameter.isAnnotationPresent(RequestParam.class)
                || parameter.isAnnotationPresent(PathVariable.class)
                || parameter.isAnnotationPresent(RequestHeader.class)
                || parameter.isAnnotationPresent(RequestPart.class);
    }

    /** The return type alone does not say what these answer. */
    private static boolean isUntyped(Method method) {
        String type = method.getGenericReturnType().getTypeName();
        return type.equals(ResponseEntity.class.getName())
                || type.endsWith("<?>")
                || type.contains("byte[]")
                || type.contains("Resource>")
                || type.contains("StreamingResponseBody");
    }

    private static boolean declaresResponse(Method method) {
        return method.isAnnotationPresent(FileResponse.class)
                || AnnotatedElementUtils.getMergedRepeatableAnnotations(method, ApiResponse.class)
                        .stream()
                        .anyMatch(response -> response.responseCode().startsWith("2"));
    }
}
