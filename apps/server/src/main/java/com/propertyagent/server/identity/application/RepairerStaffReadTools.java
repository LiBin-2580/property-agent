package com.propertyagent.server.identity.application;

import com.propertyagent.server.shared.StaffReadToolSource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.propertyagent.server.shared.StaffReadViews.*;

@Component
class RepairerStaffReadTools implements StaffReadToolSource {
    private static final List<Tool> TOOLS = List.of(
            new Tool("repairer_candidates", "查看当前小区可参与派单的已启用维修人员", SERVICE_STAFF, Map.of())
    );

    private final RepairerQueryServiceImpl repairers;

    RepairerStaffReadTools(RepairerQueryServiceImpl repairers) {
        this.repairers = repairers;
    }

    @Override
    public List<Tool> tools() {
        return TOOLS;
    }

    @Override
    public List<Section> execute(String tool, Map<String, Object> filters, int page) {
        authorize(TOOLS, tool);
        var rows = repairers.listAssignmentCandidates().stream()
                .map(item -> row(null, "name", item.name())).toList();
        return List.of(paginate("维修人员候选", "admin-workorders", columns("name", "维修人员"), rows, page));
    }
}
