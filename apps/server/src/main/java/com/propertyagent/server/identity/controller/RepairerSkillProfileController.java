package com.propertyagent.server.identity.controller;

import com.propertyagent.server.identity.api.RepairerSkillProfiles.Profile;
import com.propertyagent.server.identity.api.RepairerSkillProfiles.Skill;
import com.propertyagent.server.identity.application.RepairerSkillProfileService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/accounts/{accountId}/repair-skill-profile")
public class RepairerSkillProfileController {
    private static final String SKILL_CODE =
            "PLUMBING|ELECTRICAL|APPLIANCE|DECORATION|LOCK_HARDWARE|PUBLIC_FACILITY|GENERAL";

    private final RepairerSkillProfileService profiles;

    public RepairerSkillProfileController(RepairerSkillProfileService profiles) {
        this.profiles = profiles;
    }

    @GetMapping
    public Profile getRepairerSkillProfile(@PathVariable UUID accountId) {
        return profiles.find(accountId);
    }

    @PutMapping
    public Profile replaceRepairerSkillProfile(@PathVariable UUID accountId, @Valid @RequestBody Update request) {
        return profiles.replace(accountId, new Profile(
                Skill.valueOf(request.primarySkill()), request.secondarySkills().stream().map(Skill::valueOf).toList(),
                request.onDuty(), request.maxActiveOrders()));
    }

    public record Update(
            @NotNull @Pattern(regexp = SKILL_CODE) String primarySkill,
            @NotNull @Size(max = 6) List<@NotNull @Pattern(regexp = SKILL_CODE) String> secondarySkills,
            @NotNull Boolean onDuty,
            @NotNull @Min(1) @Max(50) Integer maxActiveOrders
    ) {}
}
