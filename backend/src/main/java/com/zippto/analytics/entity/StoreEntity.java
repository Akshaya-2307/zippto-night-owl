package com.zippto.analytics.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "stores")
public class StoreEntity {
    @Id
    @Column(name = "store_id", length = 20)
    private String storeId;

    @Column(name = "city", nullable = false, length = 32)
    private String city;

    @Column(name = "night_enabled", nullable = false)
    private boolean nightEnabled;

    public StoreEntity() {}
    public StoreEntity(String storeId, String city, boolean nightEnabled) {
        this.storeId = storeId;
        this.city = city;
        this.nightEnabled = nightEnabled;
    }

    public String getStoreId() { return storeId; }
    public String getCity() { return city; }
    public boolean isNightEnabled() { return nightEnabled; }
}
