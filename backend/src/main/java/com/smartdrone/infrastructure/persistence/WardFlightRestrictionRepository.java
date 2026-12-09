package com.smartdrone.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.smartdrone.domain.entity.WardFlightRestriction;

public interface WardFlightRestrictionRepository extends JpaRepository<WardFlightRestriction, String> {
    /** Các phường/xã đang cấm bay. */
    List<WardFlightRestriction> findByNoFlyTrue();
}
