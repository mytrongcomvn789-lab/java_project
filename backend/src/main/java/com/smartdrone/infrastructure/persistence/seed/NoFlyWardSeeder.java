package com.smartdrone.infrastructure.persistence.seed;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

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
    static final String RESOURCE = "seed/hcm-no-fly-wards.txt";

    private final WardFlightRestrictionRepository restrictions;
    private final WardBoundaryCatalog catalog;
    private final Clock clock;

    public NoFlyWardSeeder(WardFlightRestrictionRepository restrictions, WardBoundaryCatalog catalog, Clock clock) {
        this.restrictions = restrictions; this.catalog = catalog; this.clock = clock;
    }

    @Override
    @Transactional
    public void run(String... args) throws IOException {
        if (restrictions.count() > 0) return;
        var byShortName = new HashMap<String, WardBoundaryCatalog.Ward>();
        catalog.all().forEach(w -> byShortName.put(key(w.name()), w));
        var now = clock.instant();
        int added = 0;
        for (String name : names()) {
            var ward = byShortName.get(key(name));
            if (ward == null) {
                log.warn("Danh sách cấm bay: không tìm thấy phường/xã \"{}\" trong ranh giới", name);
                continue;
            }
            restrictions.save(new WardFlightRestriction(ward.code(), ward.name(), true,
                    "Danh sách cấm bay ban đầu", null, now));
            added++;
        }
        log.info("Đã nạp {} phường/xã/đặc khu cấm bay", added);
    }

    private static List<String> names() throws IOException {
        try (var reader = new BufferedReader(new InputStreamReader(
                new ClassPathResource(RESOURCE).getInputStream(), StandardCharsets.UTF_8))) {
            return reader.lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).toList();
        }
    }

    /** Khóa so tên: bỏ tiền tố đơn vị, chuẩn hóa Unicode, chữ thường ("Phường Sài Gòn" và "Sài Gòn" trùng nhau). */
    static String key(String name) {
        String n = Normalizer.normalize(name.strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        return n.replaceFirst("^(phường|xã|đặc khu) ", "");
    }
}
