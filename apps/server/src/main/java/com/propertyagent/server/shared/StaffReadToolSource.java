package com.propertyagent.server.shared;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/** Business modules expose only their registered, read-only staff assistant queries. */
public interface StaffReadToolSource {
    List<Tool> tools();

    List<Section> execute(String tool, Map<String, Object> filters, int page);

    record Tool(String name, String description, List<String> roles, Map<String, String> filters) {}

    record Column(String key, String label) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Row(Map<String, Object> values, String recordId) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Section(String title, List<Column> columns, List<Row> rows, Long total,
                   Integer page, Integer pageSize, String destination, String summary,
                   String tool, Map<String, Object> filters) {
        public Section(String title, List<Column> columns, List<Row> rows, Long total,
                       Integer page, Integer pageSize, String destination, String summary) {
            this(title, columns, rows, total, page, pageSize, destination, summary, null, null);
        }

        public Section anchored(String tool, Map<String, Object> filters) {
            return new Section(title, columns, rows, total, page, pageSize, destination, summary, tool, filters);
        }
    }
}
