package com.smartdrone.infrastructure.persistence.seed;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.application.airspace.DefaultNoFlyList;
import com.smartdrone.application.airspace.WardBoundaryCatalog;
import com.smartdrone.domain.entity.WardFlightRestriction;
import com.smartdrone.infrastructure.persistence.WardFlightRestrictionRepository;

/**
 * Nạp danh sách phường/xã/đặc khu cấm bay ban đầu (seed/hcm-no-fly-wards.txt, mỗi dòng một tên không kèm
 * "Phường"/"Xã"/"Đặc khu"). Chỉ chạy khi bảng còn trống, để không ghi đè thay đổi của quản lý.
 * Bật cùng gói trạm phường (app.seed.no-fly=true trong profile "wards").
 */
@Component
@Order(5) // trước WardStationSeeder (6): seeder trạm bỏ qua phường cấm bay
@ConditionalOnProperty(name = "app.seed.no-fly", havingValue = "true")
public class NoFlyWardSeeder implements CommandLineRunner {
    private static final Logger log = LoggerFactory.getLogger(NoFlyWardSeeder.class);
    private final WardFlightRestrictionRepository restrictions;
    private final WardBoundaryCatalog catalog;
    private final Clock clock;

    public NoFlyWardSeeder(WardFlightRestrictionRepository restrictions, WardBoundaryCatalog catalog, Clock clock) {
        this.restrictions = restrictions; this.catalog = catalog; this.clock = clock;
    }

    @Override
    @Transactional
    public void run(String... args) {
        if (restrictions.count() > 0) return;
        var now = clock.instant();
        var wards = DefaultNoFlyList.wards(catalog);
        for (var ward : wards) {
            restrictions.save(new WardFlightRestriction(ward.code(), ward.name(), true, DefaultNoFlyList.NOTE, null, now));
        }
        log.info("Đã nạp {} phường/xã/đặc khu cấm bay", wards.size());
    }
}
