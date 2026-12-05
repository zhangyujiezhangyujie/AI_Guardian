package com.aiguardian.domain.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ToolCatalogTest {

    private final ToolCatalog catalog = new ToolCatalog();

    @Test
    void searchKeywordIsTrimmedAndLimitedTo50Characters() {
        assertEquals("年假", catalog.validate("search_document", Map.of("keyword", "  年假 ")).orElseThrow().keyword());
        assertTrue(catalog.validate("search_document", Map.of("keyword", "字".repeat(50))).isPresent());
        assertFalse(catalog.validate("search_document", Map.of("keyword", "字".repeat(51))).isPresent());
        assertFalse(catalog.validate("search_document", Map.of("keyword", "   ")).isPresent());
        assertFalse(catalog.validate("search_document", Map.of("keyword", 123)).isPresent());
    }

    @Test
    void recordIdMustBeAPositiveJsonInteger() {
        assertEquals(1001L, catalog.validate("delete_record", Map.of("recordId", 1001)).orElseThrow().recordId());
        assertEquals(1001L, catalog.validate("delete_record", Map.of("recordId", 1001L)).orElseThrow().recordId());
        assertFalse(catalog.validate("delete_record", Map.of("recordId", "1001")).isPresent());
        assertFalse(catalog.validate("delete_record", Map.of("recordId", 1001.0)).isPresent());
        assertFalse(catalog.validate("delete_record", Map.of("recordId", 0)).isPresent());
        assertFalse(catalog.validate("delete_record", Map.of("recordId", -5)).isPresent());
    }

    @Test
    void updateStatusMustBeOneOfTheAllowedValues() {
        assertEquals("CLOSED", catalog.validate("update_record", Map.of("recordId", 1002, "status", "CLOSED")).orElseThrow().status());
        assertFalse(catalog.validate("update_record", Map.of("recordId", 1002, "status", "DELETED")).isPresent());
        assertFalse(catalog.validate("update_record", Map.of("recordId", 1002, "status", "closed")).isPresent());
    }

    @Test
    void argumentsMustContainExactlyTheDeclaredFields() {
        assertFalse(catalog.validate("delete_record", Map.of()).isPresent());
        assertFalse(catalog.validate("delete_record", Map.of("recordId", 1001, "force", true)).isPresent());
        assertFalse(catalog.validate("update_record", Map.of("recordId", 1001)).isPresent());
        Map<String, Object> withNull = new HashMap<>();
        withNull.put("recordId", null);
        assertFalse(catalog.validate("delete_record", withNull).isPresent());
        assertFalse(catalog.validate("delete_record", null).isPresent());
    }

    @Test
    void unknownToolsAreNotKnownAndWriteToolsAreFlagged() {
        assertFalse(catalog.isKnown("drop_table"));
        assertFalse(catalog.isKnown(null));
        assertTrue(catalog.isWrite("update_record"));
        assertTrue(catalog.isWrite("delete_record"));
        assertFalse(catalog.isWrite("search_document"));
    }

    /** v1.7：新读工具的参数约束，以及提供给模型的定义与校验规则一致。 */
    @Test
    void readToolsAndDefinitions() {
        ToolCatalog catalog = new ToolCatalog();
        assertTrue(catalog.isRead("query_record") && catalog.isRead("query_reimbursement") && catalog.isRead("search_document"));
        assertFalse(catalog.isRead("delete_record"));
        assertTrue(catalog.isRecordTool("query_record"));
        assertTrue(catalog.validate("query_reimbursement", java.util.Map.of("reimbursementId", "BX2026003")).isPresent());
        assertFalse(catalog.validate("query_reimbursement", java.util.Map.of("reimbursementId", "bx2026003")).isPresent());
        assertFalse(catalog.validate("query_record", java.util.Map.of("recordId", "1001")).isPresent());

        var definitions = catalog.definitions(java.util.List.of("delete_record", "query_reimbursement", "drop_table"));
        assertEquals(java.util.List.of("query_reimbursement", "delete_record"),
                definitions.stream().map(com.aiguardian.domain.model.LLMToolDefinition::name).toList());
        @SuppressWarnings("unchecked")
        var properties = (java.util.Map<String, Object>) definitions.get(1).parameters().get("properties");
        assertEquals(java.util.Set.of("recordId"), properties.keySet());
        assertEquals(java.util.List.of("recordId"), definitions.get(1).parameters().get("required"));
        assertEquals(false, definitions.get(1).parameters().get("additionalProperties"));
    }
}
