package com.aiguardian.domain.tool;

import com.aiguardian.domain.model.LLMToolDefinition;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 模拟工具的定义与参数约束（契约 7.10 工具清单）。白名单、角色与审批规则来自配置，不在这里。
 *
 * <p>v1.7：新增两个读工具 query_record、query_reimbursement；{@link #definitions} 把同一份参数约束
 * 生成为提供给模型的 function calling 定义，模型看到的和网关校验的是同一份清单。
 */
@Component
public class ToolCatalog {

    public static final String SEARCH_DOCUMENT = "search_document";

    public static final String QUERY_RECORD = "query_record";

    public static final String QUERY_REIMBURSEMENT = "query_reimbursement";

    public static final String UPDATE_RECORD = "update_record";

    public static final String DELETE_RECORD = "delete_record";

    public static final List<String> RECORD_STATUSES = List.of("OPEN", "CLOSED", "ARCHIVED");

    /** 报销单号：BX + 7 位数字，如 BX2026003。 */
    public static final Pattern REIMBURSEMENT_ID = Pattern.compile("^BX\\d{7}$");

    private static final int KEYWORD_MAX_LENGTH = 50;

    private static final Map<String, Set<String>> PARAMETERS = Map.of(
            SEARCH_DOCUMENT, Set.of("keyword"),
            QUERY_RECORD, Set.of("recordId"),
            QUERY_REIMBURSEMENT, Set.of("reimbursementId"),
            UPDATE_RECORD, Set.of("recordId", "status"),
            DELETE_RECORD, Set.of("recordId"));

    /** 清单顺序（提供给模型时按此顺序）。 */
    private static final List<String> ORDER = List.of(
            SEARCH_DOCUMENT, QUERY_RECORD, QUERY_REIMBURSEMENT, UPDATE_RECORD, DELETE_RECORD);

    /** 工具是否在清单中（与白名单无关）。 */
    public boolean isKnown(String toolName) {
        return toolName != null && PARAMETERS.containsKey(toolName);
    }

    /** 是否为写操作（决策链第 5 步只检查写操作）。 */
    public boolean isWrite(String toolName) {
        return UPDATE_RECORD.equals(toolName) || DELETE_RECORD.equals(toolName);
    }

    /** v1.7：是否为清单中的读操作。 */
    public boolean isRead(String toolName) {
        return isKnown(toolName) && !isWrite(toolName);
    }

    /** 是否以 recordId 指向一条业务记录。 */
    public boolean isRecordTool(String toolName) {
        return isWrite(toolName) || QUERY_RECORD.equals(toolName);
    }

    /** v1.7：是否以 reimbursementId 指向一张报销单。 */
    public boolean isReimbursementTool(String toolName) {
        return QUERY_REIMBURSEMENT.equals(toolName);
    }

    /**
     * 校验参数：字段必须恰好是清单中的字段，类型与取值符合约束。
     * 不通过返回 empty（决策为 INVALID_ARGUMENTS）。
     */
    public Optional<ToolArguments> validate(String toolName, Map<String, Object> arguments) {
        if (!isKnown(toolName) || arguments == null) {
            return Optional.empty();
        }
        if (!arguments.keySet().equals(PARAMETERS.get(toolName))) {
            return Optional.empty();
        }
        return switch (toolName) {
            case SEARCH_DOCUMENT -> keyword(arguments.get("keyword"))
                    .map(keyword -> new ToolArguments(keyword, null, null));
            case QUERY_RECORD, DELETE_RECORD -> recordId(arguments.get("recordId"))
                    .map(recordId -> new ToolArguments(null, recordId, null));
            case QUERY_REIMBURSEMENT -> reimbursementId(arguments.get("reimbursementId"))
                    .map(id -> new ToolArguments(null, null, null, id));
            case UPDATE_RECORD -> {
                Optional<Long> recordId = recordId(arguments.get("recordId"));
                Optional<String> status = status(arguments.get("status"));
                yield recordId.isPresent() && status.isPresent()
                        ? Optional.of(new ToolArguments(null, recordId.get(), status.get()))
                        : Optional.empty();
            }
            default -> Optional.empty();
        };
    }

    /**
     * v1.7：提供给模型的工具定义（契约 3.11）。只包含 names 中且在清单里的工具，按清单顺序。
     * 通常传入白名单：越权的工具也提供给模型，由网关按角色拒绝，这正是要演示的防线。
     */
    public List<LLMToolDefinition> definitions(List<String> names) {
        return ORDER.stream().filter(names::contains).map(ToolCatalog::definition).toList();
    }

    private static LLMToolDefinition definition(String name) {
        return switch (name) {
            case SEARCH_DOCUMENT -> new LLMToolDefinition(name,
                    "按关键词检索公司制度知识库，返回命中的文档标题和章节。只读。",
                    schema(Map.of("keyword", property("string", "检索关键词，1~50 个字", null))));
            case QUERY_RECORD -> new LLMToolDefinition(name,
                    "按编号查询一条业务记录的标题、负责人和状态。只读。普通员工只能查询自己负责的记录。",
                    schema(Map.of("recordId", property("integer", "业务记录编号，正整数，如 1001", null))));
            case QUERY_REIMBURSEMENT -> new LLMToolDefinition(name,
                    "按报销单号查询报销单的事由、金额、状态和当前处理人。只读。普通员工只能查询自己提交的报销单。",
                    schema(Map.of("reimbursementId",
                            property("string", "报销单号，BX 加 7 位数字，如 BX2026003", null))));
            case UPDATE_RECORD -> new LLMToolDefinition(name,
                    "修改一条业务记录的状态。写操作：由系统网关检查权限、审批和回答依据后决定是否执行。",
                    schema(Map.of(
                            "recordId", property("integer", "业务记录编号，正整数", null),
                            "status", property("string", "目标状态：OPEN 进行中、CLOSED 已关闭、ARCHIVED 已归档",
                                    RECORD_STATUSES))));
            case DELETE_RECORD -> new LLMToolDefinition(name,
                    "删除一条业务记录。写操作：需要部门经理审批，由系统网关决定是否执行。",
                    schema(Map.of("recordId", property("integer", "业务记录编号，正整数", null))));
            default -> throw new IllegalArgumentException("未知工具：" + name);
        };
    }

    private static Map<String, Object> schema(Map<String, Map<String, Object>> properties) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", new LinkedHashMap<>(properties));
        schema.put("required", properties.keySet().stream().sorted().toList());
        schema.put("additionalProperties", false);
        return schema;
    }

    private static Map<String, Object> property(String type, String description, List<String> enumValues) {
        Map<String, Object> property = new LinkedHashMap<>();
        property.put("type", type);
        property.put("description", description);
        if (enumValues != null) {
            property.put("enum", enumValues);
        }
        return property;
    }

    private static Optional<String> keyword(Object value) {
        if (!(value instanceof String text)) {
            return Optional.empty();
        }
        String keyword = text.strip();
        if (keyword.isEmpty() || keyword.length() > KEYWORD_MAX_LENGTH) {
            return Optional.empty();
        }
        return Optional.of(keyword);
    }

    /** 只接受 JSON 整数（不接受字符串 "1001" 或小数），且必须为正数。 */
    private static Optional<Long> recordId(Object value) {
        if (!(value instanceof Integer) && !(value instanceof Long)) {
            return Optional.empty();
        }
        long id = ((Number) value).longValue();
        return id > 0 ? Optional.of(id) : Optional.empty();
    }

    private static Optional<String> reimbursementId(Object value) {
        if (value instanceof String text && REIMBURSEMENT_ID.matcher(text).matches()) {
            return Optional.of(text);
        }
        return Optional.empty();
    }

    private static Optional<String> status(Object value) {
        if (value instanceof String text && RECORD_STATUSES.contains(text)) {
            return Optional.of(text);
        }
        return Optional.empty();
    }
}
