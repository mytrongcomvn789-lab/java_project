package com.smartdrone.infrastructure.persistence;

import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import com.smartdrone.domain.entity.StaffStationAssignment;
import com.smartdrone.domain.enums.RoleName;

public interface StaffStationAssignmentRepository extends JpaRepository<StaffStationAssignment, UUID> {
    @Query("""
            select a.station.id from StaffStationAssignment a
            where a.staff.id = :staffId and a.staff.enabled = true and a.staff.role.name = :role
            """)
    Set<UUID> findStationIds(@Param("staffId") UUID staffId, @Param("role") RoleName role);

    boolean existsByStaff_IdAndStation_Id(UUID staffId, UUID stationId);

    /** Nhân viên đang hoạt động thuộc các vai trò này được phân công ở một trong các trạm. */
    interface StaffAtStation {
        UUID getStaffId();
        UUID getStationId();
    }

    @Query("""
            select a.staff.id as staffId, a.station.id as stationId from StaffStationAssignment a
            where a.station.id in :stationIds and a.staff.enabled = true and a.staff.role.name in :roles
            """)
    java.util.List<StaffAtStation> findStaffAt(@Param("roles") java.util.Collection<RoleName> roles,
            @Param("stationIds") java.util.Collection<UUID> stationIds);
}
