package com.tarif.search.repository;

import com.tarif.search.model.LocalBatchJobEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface LocalBatchJobRepository extends JpaRepository<LocalBatchJobEntity, String> {
}
