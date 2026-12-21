package stirling.software.SPDF.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;

/** Spring refuses to start when it cannot tell which constructor of a bean to use. */
class BeanConstructorTest {

    @Test
    void everyComponentHasOneConstructorSpringCanChoose() throws Exception {
        var candidates =
                new ClassPathScanningCandidateComponentProvider(true)
                        .findCandidateComponents("stirling.software");
        assertFalse(candidates.isEmpty());
        TreeSet<String> ambiguous = new TreeSet<>();
        for (var candidate : candidates) {
            Class<?> type =
                    Class.forName(candidate.getBeanClassName(), false, getClass().getClassLoader());
            List<Constructor<?>> constructors = Arrays.asList(type.getDeclaredConstructors());
            boolean resolvable =
                    constructors.size() == 1
                            || constructors.stream()
                                    .anyMatch(
                                            constructor ->
                                                    constructor.getParameterCount() == 0
                                                            || constructor.isAnnotationPresent(
                                                                    Autowired.class));
            if (!resolvable) {
                ambiguous.add(type.getName());
            }
        }
        assertEquals(new TreeSet<>(), ambiguous);
    }
}
