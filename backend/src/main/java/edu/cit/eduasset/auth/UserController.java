package edu.cit.eduasset.auth;

import edu.cit.eduasset.auth.repository.UserRepository;
import edu.cit.eduasset.common.enums.Role;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /users?role=SECOND_APPROVER}: the second-approver picker in Verified Replacement (FR-3.23). */
@RestController
public class UserController {

    private final UserRepository users;

    UserController(UserRepository users) {
        this.users = users;
    }

    @GetMapping("/users")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public List<UserOptionDto> list(@RequestParam Role role) {
        return users.findByRoleAndActiveTrueOrderByName(role).stream()
                .map(user -> new UserOptionDto(user.getId(), user.getName()))
                .toList();
    }
}
