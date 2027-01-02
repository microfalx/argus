package net.microfalx.argus.spring.actuator;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.SerializationConfig;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.ValueSerializerModifier;
import tools.jackson.databind.ser.jdk.EnumSerializer;

/**
 * Writes the enums published by the Argus endpoints with their {@link Enum#name() name}, which is what the consumers
 * (e.g. the Spring Boot Admin extensions) match.
 * <p>
 * Jackson 3 writes enums with {@code toString()} by default (Jackson 2 used the name). The mapper is shared with the
 * application, so only the enums of {@value #PACKAGE_PREFIX} are changed and not the feature of the mapper.
 */
class EnumNameModule extends SimpleModule {

    private static final String PACKAGE_PREFIX = "net.microfalx.";

    EnumNameModule() {
        super("argus-enum-name");
        setSerializerModifier(new EnumNameModifier());
    }

    private static class EnumNameModifier extends ValueSerializerModifier {

        @Override
        public ValueSerializer<?> modifyEnumSerializer(SerializationConfig config, JavaType valueType,
                                                       BeanDescription.Supplier beanDescription, ValueSerializer<?> serializer) {
            // the enums with their own format (e.g. @JsonValue) have a different serializer, keep it
            if (!(serializer instanceof EnumSerializer)) return serializer;
            if (!valueType.getRawClass().getName().startsWith(PACKAGE_PREFIX)) return serializer;
            return new EnumNameSerializer();
        }
    }

    private static class EnumNameSerializer extends ValueSerializer<Enum<?>> {

        @Override
        public void serialize(Enum<?> value, JsonGenerator generator, SerializationContext context) {
            generator.writeString(value.name());
        }
    }
}
