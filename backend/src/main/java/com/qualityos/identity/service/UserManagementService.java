package com.qualityos.identity.service;

import com.qualityos.common.audit.AuditService;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.tenant.TenantContext;
import com.qualityos.identity.dto.UserRoleDtos.MemberResponse;
import com.qualityos.identity.dto.UserRoleDtos.RoleSummary;
import com.qualityos.identity.entity.Membership;
import com.qualityos.identity.entity.Permission;
import com.qualityos.identity.entity.Role;
import com.qualityos.identity.entity.User;
import com.qualityos.identity.entity.UserRole;
import com.qualityos.identity.mapper.RoleMapper;
import com.qualityos.identity.repository.MembershipRepository;
import com.qualityos.identity.repository.RoleRepository;
import com.qualityos.identity.repository.UserRepository;
import com.qualityos.identity.repository.UserRoleRepository;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import com.qualityos.subscription.service.PlanLimits;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserManagementService {

    private final MembershipRepository memberships;
    private final UserRepository users;
    private final RoleRepository roles;
    private final UserRoleRepository userRoles;
    private final RoleMapper roleMapper;
    private final AuditService audit;
    private final TenantAccessService access;
    private final PlanLimits limits;
    private final JdbcTemplate jdbc;
    private final AccountEmailService accountEmails;

    UserManagementService(
            MembershipRepository memberships,
            UserRepository users,
            RoleRepository roles,
            UserRoleRepository userRoles,
            RoleMapper roleMapper,
            AuditService audit,
            TenantAccessService access,
            PlanLimits limits,
            JdbcTemplate jdbc,
            AccountEmailService accountEmails) {
        this.memberships = memberships;
        this.users = users;
        this.roles = roles;
        this.userRoles = userRoles;
        this.roleMapper = roleMapper;
        this.audit = audit;
        this.access = access;
        this.limits = limits;
        this.jdbc = jdbc;
        this.accountEmails = accountEmails;
    }

    @Transactional(readOnly = true)
    public PageResponse<MemberResponse> list(Pageable pageable) {
        Page<Membership> page = memberships.findAll(pageable);
        Map<UUID, User> usersById = users.findAllById(page.map(Membership::getUserId).toList()).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));
        List<UUID> membershipIds = page.map(Membership::getId).toList();
        List<UserRole> assignments = userRoles.findByMembershipIdIn(membershipIds);
        Set<UUID> roleIds = assignments.stream().map(UserRole::getRoleId).collect(Collectors.toSet());
        Map<UUID, RoleSummary> rolesById = roles.findVisibleByIds(roleIds, TenantContext.getCurrentTenantId()).stream()
                .collect(Collectors.toMap(Role::getId, roleMapper::toSummary));
        Map<UUID, List<RoleSummary>> rolesByMembership = assignments.stream()
                .collect(Collectors.groupingBy(
                        UserRole::getMembershipId,
                        Collectors.mapping(a -> rolesById.get(a.getRoleId()), Collectors.toList())));
        Map<UUID, Set<UUID>> facilitiesByMembership = facilitiesOf(membershipIds);
        Set<UUID> enrolled = secondFactors();
        return PageResponse.from(page, m -> toResponse(m, usersById.get(m.getUserId()),
                rolesByMembership.getOrDefault(m.getId(), List.of()),
                facilitiesByMembership.getOrDefault(m.getId(), Set.of()), enrolled.contains(m.getUserId())));
    }

    @Transactional
    public MemberResponse updateRoles(UUID membershipId, Set<UUID> roleIds) {
        Membership membership = load(membershipId);
        List<Role> granted = loadGrantable(roleIds);
        List<UserRole> current = userRoles.findByMembershipId(membershipId);
        List<Role> previous = roles.findVisibleByIds(
                current.stream().map(UserRole::getRoleId).toList(), TenantContext.getCurrentTenantId());
        boolean losesOwner = hasOwner(previous) && !hasOwner(granted);
        if (losesOwner) {
            requireAnotherOwner();
        }
        userRoles.deleteAllInBatch(current);
        granted.forEach(role -> userRoles.save(new UserRole(membershipId, role.getId())));
        audit.record("MEMBER_ROLES_CHANGED", "Membership", membershipId,
                Map.of("roles", codes(previous)), Map.of("roles", codes(granted)));
        User user = users.findById(membership.getUserId()).orElseThrow();
        return toResponse(membership, user, granted.stream().map(roleMapper::toSummary).toList(),
                facilitiesOf(membershipId), secondFactors().contains(user.getId()));
    }

    @Transactional
    public MemberResponse updateFacilities(UUID membershipId, Set<UUID> facilityIds) {
        Membership membership = load(membershipId);
        long known = jdbc.queryForList("SELECT id FROM facilities", UUID.class).stream()
                .filter(facilityIds::contains).count();
        if (known != facilityIds.size()) {
            throw new BusinessRuleException("Choose facilities from this organisation.");
        }
        Set<UUID> previous = facilitiesOf(membershipId);
        jdbc.update("DELETE FROM membership_facilities WHERE membership_id = ?", membershipId);
        facilityIds.forEach(facility -> jdbc.update(
                "INSERT INTO membership_facilities (id, tenant_id, membership_id, facility_id) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(), TenantContext.getCurrentTenantId(), membershipId, facility));
        audit.record("MEMBER_FACILITIES_CHANGED", "Membership", membershipId,
                Map.of("facilities", previous), Map.of("facilities", facilityIds));
        User user = users.findById(membership.getUserId()).orElseThrow();
        List<UUID> roleIds = userRoles.findByMembershipId(membershipId).stream().map(UserRole::getRoleId).toList();
        return toResponse(membership, user,
                roles.findVisibleByIds(roleIds, TenantContext.getCurrentTenantId()).stream()
                        .map(roleMapper::toSummary).toList(),
                facilityIds, secondFactors().contains(user.getId()));
    }

    /** A page of members' facilities, in one query. */
    private Map<UUID, Set<UUID>> facilitiesOf(List<UUID> membershipIds) {
        if (membershipIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Set<UUID>> byMembership = new java.util.HashMap<>();
        jdbc.query("SELECT membership_id, facility_id FROM membership_facilities WHERE membership_id = ANY (?)",
                (java.sql.ResultSet row) -> {
                    byMembership.computeIfAbsent(row.getObject(1, UUID.class), key -> new java.util.HashSet<>())
                            .add(row.getObject(2, UUID.class));
                },
                (Object) membershipIds.toArray(UUID[]::new));
        return byMembership;
    }

    private Set<UUID> facilitiesOf(UUID membershipId) {
        return Set.copyOf(jdbc.queryForList(
                "SELECT facility_id FROM membership_facilities WHERE membership_id = ?", UUID.class, membershipId));
    }

    @Transactional
    public void setActive(UUID membershipId, boolean active) {
        Membership membership = load(membershipId);
        if (!active) {
            if (membership.getUserId().equals(TenantContext.getCurrentUserId())) {
                throw new BusinessRuleException("You cannot deactivate your own membership.");
            }
            List<Role> held = roles.findVisibleByIds(
                    userRoles.findByMembershipId(membershipId).stream().map(UserRole::getRoleId).toList(),
                    TenantContext.getCurrentTenantId());
            if (hasOwner(held) && membership.getStatus() == Membership.Status.ACTIVE) {
                requireAnotherOwner();
            }
        }
        if (active && membership.getStatus() != Membership.Status.ACTIVE) {
            limits.requireUserPlace();
        }
        membership.setStatus(active ? Membership.Status.ACTIVE : Membership.Status.INACTIVE);
        audit.record(active ? "MEMBER_ACTIVATED" : "MEMBER_DEACTIVATED", "Membership", membershipId);
    }

    private Set<UUID> secondFactors() {
        return Set.copyOf(jdbc.queryForList("SELECT member_second_factors()", UUID.class));
    }

    /**
     * For a member's lost phone. Refused for someone with more access than the caller, who could otherwise be made
     * easier to impersonate, and for an account others rely on too.
     */
    @Transactional
    public void resetSecondFactor(UUID membershipId) {
        Membership membership = load(membershipId);
        UUID userId = membership.getUserId();
        if (userId.equals(TenantContext.getCurrentUserId())) {
            throw new BusinessRuleException("Turn off your own two-factor authentication in My account.");
        }
        List<Role> held = roles.findVisibleByIds(
                userRoles.findByMembershipId(membershipId).stream().map(UserRole::getRoleId).toList(),
                TenantContext.getCurrentTenantId());
        AuthorityChecks.requireHolds(held.stream()
                .flatMap(role -> role.getPermissions().stream())
                .map(Permission::getCode)
                .collect(Collectors.toSet()), access.rolePermissions());
        String outcome = jdbc.queryForObject("SELECT member_second_factor_reset(?)", String.class, userId);
        switch (outcome) {
            case "OK" -> {
                audit.record("MEMBER_SECOND_FACTOR_RESET", "Membership", membershipId);
                accountEmails.sendSecondFactorReset(userId);
            }
            case "SHARED" -> throw new BusinessRuleException(
                    "This person's account is also used outside your organisation, so only support can reset it.");
            case "NONE" -> throw new BusinessRuleException("This person has no authenticator set up.");
            default -> throw new ResourceNotFoundException("User", membershipId);
        }
    }

    private Membership load(UUID id) {
        return memberships.findById(id).orElseThrow(() -> new ResourceNotFoundException("User", id));
    }

    List<Role> loadGrantable(Collection<UUID> roleIds) {
        List<Role> found = roles.findVisibleByIds(roleIds, TenantContext.getCurrentTenantId());
        if (found.size() != roleIds.size()) {
            throw new BusinessRuleException("One or more roles do not exist.");
        }
        AuthorityChecks.requireHolds(found.stream()
                .flatMap(role -> role.getPermissions().stream())
                .map(Permission::getCode)
                .collect(Collectors.toSet()), access.rolePermissions());
        return found;
    }

    private void requireAnotherOwner() {
        Role owner = roles.findSystemRole(Role.OWNER).orElseThrow();
        if (memberships.countActiveWithRole(owner.getId()) <= 1) {
            throw new BusinessRuleException("An organisation must keep at least one active owner.");
        }
    }

    private static boolean hasOwner(List<Role> roles) {
        return roles.stream().anyMatch(role -> Role.OWNER.equals(role.getCode()));
    }

    private static List<String> codes(List<Role> roles) {
        return roles.stream().map(Role::getCode).toList();
    }

    private static MemberResponse toResponse(
            Membership membership, User user, List<RoleSummary> roles, Set<UUID> facilityIds, boolean secondFactor) {
        return new MemberResponse(
                membership.getId(),
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                membership.getStatus().name(),
                roles,
                facilityIds,
                secondFactor);
    }
}
