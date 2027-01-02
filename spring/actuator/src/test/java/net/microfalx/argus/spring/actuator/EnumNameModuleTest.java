package net.microfalx.argus.spring.actuator;

import com.fasterxml.jackson.annotation.JsonValue;
import net.microfalx.argus.api.LoggerEvent;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class EnumNameModuleTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class, ActuatorAutoConfiguration.class));

    @Test
    void argusEnumsAreWrittenByName() {
        LoggerEvent.Level level = LoggerEvent.Level.values()[0];
        // otherwise the test does not prove anything
        assertThat(level.toString()).isNotEqualTo(level.name());
        contextRunner.run(context -> assertThat(write(context.getBean(JsonMapper.class), level)).isEqualTo(level.name()));
    }

    @Test
    void propertiesDoNotChangeArgusEnums() {
        LoggerEvent.Level level = LoggerEvent.Level.values()[0];
        contextRunner.withPropertyValues("spring.jackson.datatype.enum.write-enums-using-to-string=true")
                .run(context -> assertThat(write(context.getBean(JsonMapper.class), level)).isEqualTo(level.name()));
    }

    @Test
    void customFormatIsKept() {
        contextRunner.run(context -> assertThat(write(context.getBean(JsonMapper.class), CustomFormat.VALUE)).isEqualTo("custom"));
    }

    @Test
    void otherEnumsFollowTheMapper() {
        // stands for an enum of the application: outside net.microfalx, written with the defaults of the mapper
        TimeUnit unit = TimeUnit.SECONDS;
        contextRunner.withPropertyValues("spring.jackson.datatype.enum.write-enums-to-lowercase=true",
                        "spring.jackson.datatype.enum.write-enums-using-to-string=false")
                .run(context -> assertThat(write(context.getBean(JsonMapper.class), unit)).isEqualTo("seconds"));
    }

    private static Object write(JsonMapper mapper, Enum<?> value) {
        return mapper.readValue(mapper.writeValueAsString(Map.of("value", value)), Map.class).get("value");
    }

    enum CustomFormat {
        VALUE;

        @JsonValue
        String format() {
            return "custom";
        }
    }
}
