package com.propertyagent.server.property.application;

import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.StaffReadToolSource;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.propertyagent.server.shared.StaffReadViews.*;

@Component
class PropertyStaffReadTools implements StaffReadToolSource {
    private static final int LEDGER_LOOKUP_BATCH = 100;
    private static final Pattern NAME_SPACING = Pattern.compile("[\\p{javaWhitespace}\\p{Zs}]");
    private static final List<Tool> TOOLS = List.of(
            new Tool("community", "查看当前小区名称和地址", ALL_STAFF, Map.of()),
            new Tool("buildings", "查看当前小区的楼栋台账", ADMIN_STAFF, Map.of()),
            new Tool("units", "通过楼栋或关键词查看房屋台账", ADMIN_STAFF,
                    Map.of("buildingId", "楼栋 UUID", "keyword", "房屋关键词")),
            new Tool("unit_bindings", "查询房屋绑定关系、主要缴费人及起止日期", ADMIN_STAFF,
                    Map.of("unitId", "已知房屋 UUID，与 unitName 二选一，不能猜测",
                            "unitName", "精确房号或含楼栋的完整房屋名称，与 unitId 二选一",
                            "buildingName", "可选，已知的完整楼栋名称，与 unitName 一起使用"))
    );

    private final PropertyLedgerApplicationService ledger;

    PropertyStaffReadTools(PropertyLedgerApplicationService ledger) {
        this.ledger = ledger;
    }

    @Override
    public List<Tool> tools() {
        return TOOLS;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Section> execute(String tool, Map<String, Object> filters, int page) {
        authorize(TOOLS, tool);
        return List.of(switch (tool) {
            case "community" -> community();
            case "buildings" -> buildings(page);
            case "units" -> units(filters, page);
            case "unit_bindings" -> bindings(filters, page);
            default -> throw new IllegalArgumentException("Unknown property query");
        });
    }

    private String ledgerDestination() {
        // The ledger page is currently visible to manager and customer service staff.
        return SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .anyMatch(authority -> SERVICE_STAFF.contains(authority.getAuthority())) ? "admin-community" : null;
    }

    private Section community() {
        var item = ledger.getCommunity();
        return table("当前小区", ledgerDestination(), columns("name", "小区", "address", "地址"),
                List.of(row(null, "name", item.name(), "address", item.address())));
    }

    private Section buildings(int page) {
        var rows = ledger.listBuildings().stream()
                .map(item -> row(item.id(), "name", item.name(), "code", item.code())).toList();
        return paginate("楼栋台账", ledgerDestination(), columns("name", "楼栋", "code", "楼栋编码"), rows, page);
    }

    private Section units(Map<String, Object> filters, int page) {
        var result = ledger.listUnits(uuid(filters, "buildingId", false), string(filters, "keyword"), offset(page), LIMIT);
        var rows = result.items().stream().map(item -> row(item.id(), "building", item.buildingName(),
                "unit", item.name(), "area", item.area())).toList();
        return page("房屋台账", ledgerDestination(), columns("building", "楼栋", "unit", "房屋", "area", "面积（㎡）"),
                rows, result.total(), page);
    }

    private Section bindings(Map<String, Object> filters, int page) {
        var rows = ledger.listUnitBindings(bindingUnitId(filters)).stream()
                .map(item -> row(null, "unit", item.unitName(), "name", item.ownerName(), "primary", item.isPrimaryPayer(),
                        "from", item.effectiveFrom(), "to", item.effectiveTo())).toList();
        return paginate("房屋绑定关系", ledgerDestination(), columns("unit", "房屋", "name", "绑定业主",
                "primary", "主要缴费人", "from", "生效日期", "to", "结束日期"), rows, page);
    }

    private UUID bindingUnitId(Map<String, Object> filters) {
        UUID id = uuid(filters, "unitId", false);
        String unit = string(filters, "unitName");
        String building = string(filters, "buildingName");
        if ((id == null) == (unit == null) || (id != null && building != null)) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "请提供房屋 UUID 或精确的房屋名称。可以同时补充楼栋。");
        }
        if (id != null) return id;

        String unitName = comparableName(unit);
        String buildingName = building == null ? null : comparableName(building);
        UUID match = null;
        for (long start = 0; ; start += LEDGER_LOOKUP_BATCH) {
            var result = ledger.listUnits(null, null, start, LEDGER_LOOKUP_BATCH);
            for (var item : result.items()) {
                String itemUnit = comparableName(item.name());
                String itemBuilding = comparableName(item.buildingName());
                if ((buildingName != null && !buildingName.equalsIgnoreCase(itemBuilding))
                        || !matchesUnit(unitName, itemBuilding, itemUnit)) {
                    continue;
                }
                if (match != null) {
                    throw new BusinessException("AMBIGUOUS_UNIT", HttpStatus.BAD_REQUEST,
                            "房屋名称对应多条台账，请补充楼栋或房屋 UUID。");
                }
                match = item.id();
            }
            if (result.items().size() < LEDGER_LOOKUP_BATCH || start + result.items().size() >= result.total()) break;
        }
        if (match == null) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "未找到该房屋。");
        }
        return match;
    }

    private static String comparableName(String value) {
        return value == null ? "" : NAME_SPACING.matcher(value).replaceAll("");
    }

    private static boolean matchesUnit(String requested, String building, String unit) {
        return requested.equalsIgnoreCase(unit) || requested.equalsIgnoreCase(building + unit)
                || requested.equalsIgnoreCase(building + "-" + unit) || requested.equalsIgnoreCase(building + "/" + unit);
    }
}
