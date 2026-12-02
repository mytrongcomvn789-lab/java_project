package com.smartdrone.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import com.smartdrone.domain.entity.PricingPolicy;

public interface PricingPolicyRepository extends JpaRepository<PricingPolicy, Integer> { }
