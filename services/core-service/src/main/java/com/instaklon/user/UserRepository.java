package com.instaklon.user;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface UserRepository extends JpaRepository<User, Long> {

	List<User> findByUsernameContainingIgnoreCaseOrderByUsernameAsc(String username, Pageable pageable);

}
