package com.propertyagent.server.property.application;

import com.propertyagent.server.property.dto.BindingResponse;
import com.propertyagent.server.property.dto.UnitPage;
import com.propertyagent.server.property.dto.UnitResponse;
import com.propertyagent.server.shared.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PropertyStaffReadToolsTest {
    private final PropertyLedgerApplicationService ledger = mock(PropertyLedgerApplicationService.class);
    private final PropertyStaffReadTools source = new PropertyStaffReadTools(ledger);
    private final UnitResponse north = unit("1栋", "903");
    private final UnitResponse south = unit("2栋", "903");

    @BeforeEach
    void authenticate() {
        var auth = new UsernamePasswordAuthenticationToken("staff", null, List.of(new SimpleGrantedAuthority("ROLE-002")));
        SecurityContextHolder.getContext().setAuthentication(auth);
        when(ledger.listUnits(null, null, 0L, 100)).thenReturn(new UnitPage(0, 100, 2, List.of(north, south)));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void resolvesBuildingAndRoomTogetherOrSeparately() {
        when(ledger.listUnitBindings(south.id())).thenReturn(List.of(new BindingResponse(UUID.randomUUID(), south.id(),
                south.name(), UUID.randomUUID(), "测试业主", true, LocalDate.of(2026, 1, 1), null, "1")));

        for (var filters : List.<Map<String, Object>>of(Map.of("unitName", "2栋 903"),
                Map.of("buildingName", "2栋", "unitName", "903"))) {
            var section = source.execute("unit_bindings", filters, 1).get(0);
            assertThat(section.rows()).singleElement().satisfies(row ->
                    assertThat(row.values()).containsEntry("name", "测试业主").containsEntry("primary", true));
        }
    }

    @Test
    void ambiguousAndMissingNamesDoNotReadAnyBindings() {
        assertThatThrownBy(() -> source.execute("unit_bindings", Map.of("unitName", "903"), 1))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getCode()).isEqualTo("AMBIGUOUS_UNIT"));
        assertThatThrownBy(() -> source.execute("unit_bindings", Map.of("unitName", "2栋904"), 1))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(ledger, never()).listUnitBindings(any());
    }

    private static UnitResponse unit(String building, String room) {
        return new UnitResponse(UUID.randomUUID(), UUID.randomUUID(), building, room, null, null, "1");
    }
}
