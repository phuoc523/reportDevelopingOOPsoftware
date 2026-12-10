package com.scentstation.identity.account;

import com.scentstation.identity.account.AccountRequests.*;
import com.scentstation.identity.audit.AuditService;
import com.scentstation.identity.dto.SearchPage;
import com.scentstation.identity.entity.Role;
import com.scentstation.identity.entity.User;
import com.scentstation.identity.rbac.AccessPolicy;
import com.scentstation.identity.rbac.Permission;
import com.scentstation.identity.rbac.RolePermissions;
import com.scentstation.identity.repository.UserRepository;
import com.scentstation.identity.tenant.TenantService;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountAdminService {
    private static final Set<Role> BRAND_ASSIGNABLE = EnumSet.of(
        Role.OPERATIONS_MANAGER, Role.TECHNICIAN, Role.INVENTORY_STAFF, Role.CUSTOMER);

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final TenantService tenants;
    private final AccessPolicy access;
    private final AuditService audit;

    public AccountAdminService(UserRepository users, PasswordEncoder encoder,
                               TenantService tenants, AccessPolicy access, AuditService audit) {
        this.users = users; this.encoder = encoder; this.tenants = tenants;
        this.access = access; this.audit = audit;
    }

    private void requireAdmin(boolean platform) {
        if (platform ? !access.platform() : !access.has(Permission.BRAND_USER_MANAGE))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Administrator permission required");
    }

    private Long effectiveTenant(Long requested, boolean platform) {
        requireAdmin(platform);
        if (platform) return requested;
        Long own = access.current().tenantId();
        if (own == null || (requested != null && !own.equals(requested)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Wrong tenant");
        tenants.requireActive(own);
        return own;
    }

    private void checkRoles(Set<Role> requested, boolean platform) {
        if (requested == null || requested.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Roles required");
        if (!platform && !BRAND_ASSIGNABLE.containsAll(requested))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cannot assign privileged role");
        if (requested.contains(Role.ADMIN) || requested.contains(Role.STAFF))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Legacy roles cannot be assigned to new accounts");
        if (requested.contains(Role.PLATFORM_SUPER_ADMIN) && requested.size() != 1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Platform administrator must have a single platform role");
    }

    private User target(Long id, boolean platform, boolean forUpdate) {
        requireAdmin(platform);
        User target = (forUpdate ? users.findByIdForUpdate(id) : users.findById(id)).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        if (!platform && !Objects.equals(access.current().tenantId(), target.getTenantId()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cannot manage another tenant");
        if (!platform) tenants.requireActive(target.getTenantId());
        if (!platform && RolePermissions.effectiveRoles(target.getRoles(), target.getRole()).stream()
            .anyMatch(r -> !BRAND_ASSIGNABLE.contains(r)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cannot manage a privileged account");
        return target;
    }

    @Transactional
    public AccountResponse create(Create request, boolean platform) {
        Long tenantId = effectiveTenant(request.tenantId(), platform);
        checkRoles(request.roles(), platform);
        if (request.roles().contains(Role.PLATFORM_SUPER_ADMIN)) {
            if (tenantId != null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Platform account cannot have tenant");
        } else if (tenantId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Brand account requires tenant");
        }
        if (tenantId != null) tenants.requireActive(tenantId);
        if (users.existsByUsername(request.username().trim()) || users.existsByEmail(request.email().trim().toLowerCase(Locale.ROOT)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username or email already exists");
        User u = new User(request.username().trim(), request.email().trim().toLowerCase(Locale.ROOT),
            encoder.encode(request.password()), request.fullName().trim(), request.roles().iterator().next());
        u.setRoles(request.roles());
        u.setTenantId(tenantId);
        u.setLocationIds(validIds(request.locationIds()));
        u.setMachineIds(validIds(request.machineIds()));
        u = users.save(u);
        audit.record(access.current().id(), tenantId, "ACCOUNT_CREATED", "USER", id(u), null, u.getRoles().toString());
        return AccountResponse.from(u);
    }

    public List<AccountResponse> list(boolean platform, Long tenantId) {
        requireAdmin(platform);
        List<User> result = platform
            ? (tenantId == null ? users.findAll() : users.findByTenantId(tenantId))
            : users.findByTenantId(access.current().tenantId());
        return result.stream().map(AccountResponse::from).toList();
    }

    public List<AccountResponse> listTechnicians() {
        boolean allowed = access.platform()
            || access.has(Permission.MAINTENANCE_MANAGE)
            || access.has(Permission.ALERT_MANAGE)
            || access.has(Permission.BRAND_USER_MANAGE);
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Technician list permission required");
        }
        Long tenantId = access.current().tenantId();
        List<User> result = tenantId == null ? users.findAll() : users.findByTenantId(tenantId);
        return result.stream()
            .filter(u -> u.isActive() && !u.isLocked())
            .filter(u -> RolePermissions.effectiveRoles(u.getRoles(), u.getRole()).contains(Role.TECHNICIAN))
            .map(AccountResponse::from)
            .toList();
    }

    public AccountResponse detail(Long id, boolean platform) {
        return AccountResponse.from(target(id, platform, false));
    }

    @Transactional(readOnly = true)
    public SearchPage<AccountResponse> search(boolean platform, Long requestedTenantId,
                                             AccountSearch filters, int page, int size) {
        Long tenantId = effectiveTenant(requestedTenantId, platform);
        var result = users.findAll(filters.within(tenantId), SearchPage.request(page, size, "id"));
        return SearchPage.from(result.map(AccountResponse::from));
    }

    @Transactional
    public AccountResponse updateProfile(Long id, Profile r, boolean platform) {
        User u = target(id, platform, true);
        String email = r.email().trim().toLowerCase(Locale.ROOT);
        if (!u.getEmail().equals(email) && users.existsByEmail(email)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already exists");
        }
        String beforeUsername = u.getUsername();
        if (r.username() != null && !r.username().isBlank()) {
            String nextUsername = r.username().trim();
            if (nextUsername.length() < 3 || nextUsername.length() > 80 || nextUsername.chars().anyMatch(Character::isWhitespace)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tên đăng nhập phải từ 3 đến 80 ký tự và không chứa khoảng trắng.");
            }
            if (!beforeUsername.equals(nextUsername)) {
                if (users.existsByUsername(nextUsername)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Tên đăng nhập đã tồn tại.");
                }
                u.setUsername(nextUsername);
            }
        }
        String fullName = r.fullName().trim();
        if (beforeUsername.equals(u.getUsername()) && u.getEmail().equals(email)
                && u.getFullName().equals(fullName)) return AccountResponse.from(u);
        u.setEmail(email);
        u.setFullName(fullName);
        String summary = beforeUsername.equals(u.getUsername())
            ? "profile fields updated"
            : "username:" + beforeUsername + "->" + u.getUsername();
        audit.record(access.current().id(), u.getTenantId(), "ACCOUNT_PROFILE_UPDATED", "USER", id(u), beforeUsername, summary);
        return AccountResponse.from(u);
    }

    @Transactional
    public AccountResponse roles(Long id, Roles r, boolean platform) {
        User u = target(id, platform, true);
        checkRoles(r.roles(), platform);
        if (r.roles().contains(Role.PLATFORM_SUPER_ADMIN) && u.getTenantId() != null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Platform role requires platform account");
        if (!r.roles().contains(Role.PLATFORM_SUPER_ADMIN) && u.getTenantId() == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Brand role requires tenant");
        if (u.getId().equals(access.current().id()) && !r.roles().equals(u.getRoles()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot change own roles");
        Set<Role> before = RolePermissions.effectiveRoles(u.getRoles(), u.getRole());
        if (u.getRoles().equals(r.roles())) return AccountResponse.from(u);
        u.setRoles(r.roles());
        if (!before.equals(r.roles())) {
            Set<Permission> previous = Set.copyOf(u.getPermissionGrants());
            Set<Permission> retained = new HashSet<>(previous);
            retained.removeIf(permission -> !RolePermissions.mayBrandDelegate(permission)
                || !RolePermissions.compatibleWithRoles(permission, r.roles()));
            if (!retained.equals(previous)) {
                u.setPermissionGrants(retained);
                audit.record(access.current().id(), u.getTenantId(), "GRANTS_CHANGED", "USER", id(u),
                    previous.toString(), retained.toString());
            }
        }
        audit.record(access.current().id(), u.getTenantId(), "ROLES_CHANGED", "USER", id(u), before.toString(), u.getRoles().toString());
        return AccountResponse.from(u);
    }

    @Transactional
    public AccountResponse grants(Long id, Grants r, boolean platform) {
        User u = target(id, platform, true);
        if (r.permissions().stream().anyMatch(RolePermissions::isPlatformOnly))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Platform privileges are role-controlled, not delegated");
        Set<Role> targetRoles = RolePermissions.effectiveRoles(u.getRoles(), u.getRole());
        if (r.permissions().stream().anyMatch(p -> !RolePermissions.mayBrandDelegate(p)
                || !RolePermissions.compatibleWithRoles(p, targetRoles)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Explicit permission is not compatible with the target staff roles");
        Set<Permission> before = Set.copyOf(u.getPermissionGrants());
        if (before.equals(r.permissions())) return AccountResponse.from(u);
        u.setPermissionGrants(r.permissions());
        audit.record(access.current().id(), u.getTenantId(), "GRANTS_CHANGED", "USER", id(u), before.toString(), r.permissions().toString());
        return AccountResponse.from(u);
    }

    @Transactional
    public AccountResponse status(Long id, Status r, boolean platform) {
        User u = target(id, platform, true);
        if (u.getId().equals(access.current().id()) && (!r.active() || r.locked()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot deactivate or lock own account");
        if (u.isActive() == r.active() && u.isLocked() == r.locked()) return AccountResponse.from(u);
        if (u.isActive() != r.active()) u.setActive(r.active());
        if (u.isLocked() != r.locked()) u.setLocked(r.locked());
        audit.record(access.current().id(), u.getTenantId(), "ACCOUNT_STATUS_CHANGED", "USER", id(u), null,
            "active=" + u.isActive() + ",locked=" + u.isLocked());
        return AccountResponse.from(u);
    }

    @Transactional
    public AccountResponse scopes(Long id, Scopes r, boolean platform) {
        User u = target(id, platform, true);
        Set<Long> locations = validIds(r.locationIds());
        Set<Long> machines = validIds(r.machineIds());
        boolean locationsChanged = !u.getLocationIds().equals(locations);
        boolean machinesChanged = !u.getMachineIds().equals(machines);
        if (!locationsChanged && !machinesChanged) return AccountResponse.from(u);
        if (locationsChanged) u.setLocationIds(locations);
        if (machinesChanged) u.setMachineIds(machines);
        audit.record(access.current().id(), u.getTenantId(), "SCOPES_CHANGED", "USER", id(u), null, "updated");
        return AccountResponse.from(u);
    }

    @Transactional
    public void resetPassword(Long id, Password r, boolean platform) {
        User u = target(id, platform, true);
        Set<Role> targetRoles = RolePermissions.effectiveRoles(u.getRoles(), u.getRole());
        if (targetRoles.contains(Role.CUSTOMER)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Quản trị viên không có quyền xem hoặc đặt lại mật khẩu tài khoản khách hàng.");
        }
        u.setPassword(encoder.encode(r.newPassword()));
        audit.record(access.current().id(), u.getTenantId(), "PASSWORD_RESET", "USER", id(u), null, "reset");
    }

    @Transactional
    public AccountResponse approveRegistration(Long id, boolean platform) {
        User u = target(id, platform, true);
        if (!u.isPendingApproval()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tài khoản này không ở trạng thái chờ phê duyệt.");
        }
        u.setPendingApproval(false);
        if (!u.isActive()) u.setActive(true);
        if (u.isLocked()) u.setLocked(false);
        users.save(u);
        audit.record(access.current().id(), u.getTenantId(), "STAFF_REGISTRATION_APPROVED", "USER", id(u),
            "PENDING_APPROVAL", u.getRoles().toString());
        return AccountResponse.from(u);
    }

    @Transactional
    public AccountResponse rejectRegistration(Long id, boolean platform) {
        User u = target(id, platform, true);
        if (!u.isPendingApproval()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tài khoản này không ở trạng thái chờ phê duyệt.");
        }
        u.setPendingApproval(false);
        u.setActive(false);
        u.setLocked(true);
        u.setRoles(Set.of(Role.STAFF));
        u.setPermissionGrants(Set.of());
        u.setLocationIds(Set.of());
        u.setMachineIds(Set.of());
        users.save(u);
        audit.record(access.current().id(), u.getTenantId(), "STAFF_REGISTRATION_REJECTED", "USER", id(u),
            "PENDING_APPROVAL", "REJECTED");
        return AccountResponse.from(u);
    }

    private static String id(User u) { return u.getId().toString(); }
    private static Set<Long> validIds(Set<Long> ids) {
        if (ids == null) return Set.of();
        if (ids.stream().anyMatch(x -> x == null || x <= 0))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid operational scope ID");
        return ids;
    }
}
