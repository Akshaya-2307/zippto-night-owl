package com.zippto.analytics.repository;

import com.zippto.analytics.entity.StoreEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface StoreRepository extends JpaRepository<StoreEntity, String> {
    List<StoreEntity> findByCityOrderByStoreIdAsc(String city);
    List<StoreEntity> findAllByOrderByCityAscStoreIdAsc();
}
