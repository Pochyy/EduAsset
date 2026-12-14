package edu.cit.eduasset.auth.repository;

import edu.cit.eduasset.auth.entity.UserEntity;
import edu.cit.eduasset.common.enums.Role;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<UserEntity, String> {
    Optional<UserEntity> findByEmail(String email);

    List<UserEntity> findByRoleAndActiveTrueOrderByName(Role role);
}
