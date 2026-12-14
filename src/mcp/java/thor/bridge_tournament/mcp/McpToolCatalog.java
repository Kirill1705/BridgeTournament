package thor.bridge_tournament.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import thor.bridge_tournament.core.exception.BoardEntryStateException;
import thor.bridge_tournament.core.exception.DomainException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.presentation.DomainErrorMessages;
import thor.bridge_tournament.mcp.auth.McpPendingProfile;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class McpToolCatalog {
    public static final String PENDING_PROFILE = McpToolCatalog.class.getName() + ".pendingProfile";
    private static final Logger LOG = LoggerFactory.getLogger(McpToolCatalog.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private McpToolCatalog() {}

    public static SyncToolSpecification read(String name, String description, Handler handler, Field... fields) {
        return tool(name, description, false, false, handler, fields);
    }

    public static SyncToolSpecification write(String name, String description, boolean destructive, Handler handler, Field... fields) {
        return tool(name, description, true, destructive, handler, fields);
    }

    private static SyncToolSpecification tool(String name, String description, boolean writable,
                                              boolean destructive, Handler handler, Field... fields) {
        List<Field> arguments = List.of(fields);
        McpSchema.Tool definition = McpSchema.Tool.builder().name(name).description(description)
                .inputSchema(McpSchema.JsonSchema.builder().type("object").properties(properties(arguments))
                        .required(requiredFields(arguments)).additionalProperties(false).build())
                .annotations(McpSchema.ToolAnnotations.builder().readOnlyHint(!writable).destructiveHint(destructive)
                        .idempotentHint(!writable).openWorldHint(false).build()).build();
        return new SyncToolSpecification(definition, (context, request) -> {
            UUID actor = context.get(McpReadTools.ACTOR) instanceof UUID user ? user : null;
            McpPendingProfile pending = context.get(PENDING_PROFILE) instanceof McpPendingProfile profile ? profile : null;
            if (actor == null && (pending == null || !name.equals("save_my_profile"))) {
                return pending == null ? error("AUTH_REQUIRED", "Подключите приложение к BridgeTournament.")
                        : error("PROFILE_REQUIRED", "Сначала заполните профиль через save_my_profile.");
            }
            if (writable && !Boolean.TRUE.equals(context.get(McpReadTools.WRITABLE))) {
                return error("WRITE_SCOPE_REQUIRED", "Для этого действия подключите приложение с разрешением на изменения.");
            }
            try {
                Parameters params = new Parameters(request.arguments() == null ? Map.of() : request.arguments(), pending);
                return response(handler.call(actor, params), false);
            } catch (ToolError problem) {
                return error(problem.code(), problem.getMessage());
            } catch (TournamentSelectionChangedException | ResourceNotFoundException ignored) {
                return error("NOT_AVAILABLE", "Выбранный турнир или запись недоступны.");
            } catch (TournamentAccessException denied) {
                return error(denied.getReason().name(), DomainErrorMessages.describe(denied));
            } catch (DomainException validation) {
                String reason = switch (validation) {
                    case BoardEntryStateException board -> board.getReason().name();
                    case TournamentStateException tournament -> tournament.getOperation() + "@" + tournament.getStatus();
                    default -> validation.getClass().getSimpleName();
                };
                LOG.info("mcp_domain_rejection call_id={} tool={} actor_id={} reason={}", MDC.get(McpToolLog.CALL_ID), name, actor, reason);
                return error("OPERATION_REJECTED", DomainErrorMessages.describe(validation));
            } catch (IllegalArgumentException ignored) {
                return error("INVALID_ARGUMENT", "Проверьте значения аргументов инструмента.");
            } catch (RuntimeException unexpected) {
                LOG.error("MCP tool failed, call_id={} tool={} actor_id={}", MDC.get(McpToolLog.CALL_ID), name, actor, unexpected);
                return error("INTERNAL_ERROR", "Операция временно недоступна. Повторите запрос позже.");
            }
        });
    }

    private static McpSchema.CallToolResult error(String code, String message) {
        return response(Map.of("code", code, "message", message), true);
    }

    private static McpSchema.CallToolResult response(Object value, boolean error) {
        Object structured = value == null ? Map.of("completed", true) : value;
        try {
            return McpSchema.CallToolResult.builder().structuredContent(structured)
                    .addTextContent(JSON.writeValueAsString(structured)).isError(error).build();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize MCP response", e);
        }
    }

    public static Field required(String name, String type) {
        return new Field(name, Map.of("type", type), true);
    }

    public static Field optional(String name, String type) {
        return new Field(name, Map.of("type", type), false);
    }

    public static Field choice(String name, boolean required, String... values) {
        return new Field(name, Map.of("type", "string", "enum", List.of(values)), required);
    }

    public static Field uuid(String name, boolean required) {
        return new Field(name, Map.of("type", "string", "format", "uuid"), required);
    }

    public static Field array(String name, String itemType) {
        return new Field(name, Map.of("type", "array", "items", Map.of("type", itemType)), false);
    }

    public static Field object(String name, boolean required, Field... fields) {
        return new Field(name, objectSchema(List.of(fields)), required);
    }

    private static Map<String, Object> objectSchema(List<Field> fields) {
        return Map.of("type", "object", "properties", properties(fields), "required", requiredFields(fields),
                "additionalProperties", false);
    }

    private static Map<String, Object> properties(List<Field> fields) {
        Map<String, Object> properties = new LinkedHashMap<>();
        for (Field field : fields) properties.put(field.name(), field.schema());
        return properties;
    }

    private static List<String> requiredFields(List<Field> fields) {
        return fields.stream().filter(Field::required).map(Field::name).toList();
    }

    public record Field(String name, Map<String, Object> schema, boolean required) {}

    @FunctionalInterface
    public interface Handler {
        Object call(UUID actor, Parameters arguments);
    }

    public record Parameters(Map<String, Object> values, McpPendingProfile pendingProfile) {
        public Parameters(Map<String, Object> values) {
            this(values, null);
        }

        public void validate(List<Field> fields) {
            if (!McpJsonDefaults.getSchemaValidator().validate(objectSchema(fields), values).valid()) {
                throw new ToolError("INVALID_ARGUMENT", "Сверьте arguments со схемой выбранной операции в tools/list.");
            }
        }
        public String text(String name) {
            if (values.get(name) instanceof String value && !value.isBlank()) return value;
            throw new ToolError("INVALID_ARGUMENT", "Укажите аргумент " + name + ".");
        }

        public String text(String name, String fallback) {
            return values.containsKey(name) ? text(name) : fallback;
        }

        public UUID id(String name) {
            String value = text(name);
            UUID id = UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value)) throw new ToolError("INVALID_ARGUMENT", "Проверьте ID " + name + ".");
            return id;
        }

        public UUID optionalId(String name) {
            return values.containsKey(name) ? id(name) : null;
        }

        public int number(String name) {
            if (values.get(name) instanceof Number number) {
                int integer = number.intValue();
                if (number.doubleValue() == integer) return integer;
            }
            throw new ToolError("INVALID_ARGUMENT", "Укажите целое число в " + name + ".");
        }

        public int number(String name, int fallback) {
            return values.containsKey(name) ? number(name) : fallback;
        }

        public boolean bool(String name, boolean fallback) {
            if (!values.containsKey(name)) return fallback;
            if (values.get(name) instanceof Boolean value) return value;
            throw new ToolError("INVALID_ARGUMENT", "Проверьте логическое значение " + name + ".");
        }

        public Object value(String name) {
            return values.get(name);
        }

        public Parameters object(String name) {
            if (!(values.get(name) instanceof Map<?, ?> value)) {
                throw new ToolError("INVALID_ARGUMENT", "Укажите объект " + name + ".");
            }
            Map<String, Object> result = new LinkedHashMap<>();
            value.forEach((key, item) -> result.put(key.toString(), item));
            return new Parameters(result);
        }
    }

    public static final class ToolError extends RuntimeException {
        private final String code;

        public ToolError(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }
}
