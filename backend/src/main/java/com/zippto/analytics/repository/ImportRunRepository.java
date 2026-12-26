package com.zippto.analytics.repository;

import com.zippto.analytics.entity.ImportRunEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ImportRunRepository extends JpaRepository<ImportRunEntity, String> {
    Optional<ImportRunEntity> findTopByOrderByStartedAtDesc();
    List<ImportRunEntity> findTop20ByOrderByStartedAtDesc();
}
