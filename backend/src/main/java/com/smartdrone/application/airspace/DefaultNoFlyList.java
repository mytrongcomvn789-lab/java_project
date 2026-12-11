package com.smartdrone.application.airspace;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;

import com.smartdrone.application.airspace.WardBoundaryCatalog.Ward;

/**
 * Danh sách phường/xã/đặc khu cấm bay ban đầu (seed/hcm-no-fly-wards.txt, mỗi dòng một tên không kèm
 * "Phường"/"Xã"/"Đặc khu"). Dùng cho lần nạp đầu khi khởi động và nút "Nạp danh sách mặc định".
 */
public final class DefaultNoFlyList {
    public static final String NOTE = "Danh sách cấm bay ban đầu";
    static final String RESOURCE = "seed/hcm-no-fly-wards.txt";
    private static final Logger log = LoggerFactory.getLogger(DefaultNoFlyList.class);

    private DefaultNoFlyList() { }

    /** Các đơn vị trong danh sách mà có ranh giới; tên không khớp thì ghi log và bỏ qua. */
    public static List<Ward> wards(WardBoundaryCatalog catalog) {
        var byShortName = new HashMap<String, Ward>();
        catalog.all().forEach(w -> byShortName.put(key(w.name()), w));
        return names().stream().map(name -> {
            var ward = byShortName.get(key(name));
            if (ward == null) log.warn("Danh sách cấm bay: không tìm thấy phường/xã \"{}\" trong ranh giới", name);
            return ward;
        }).filter(java.util.Objects::nonNull).distinct().toList();
    }

    private static List<String> names() {
        try (var reader = new BufferedReader(new InputStreamReader(
                new ClassPathResource(RESOURCE).getInputStream(), StandardCharsets.UTF_8))) {
            return reader.lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Không đọc được " + RESOURCE, e);
        }
    }

    /** Khóa so tên: bỏ tiền tố đơn vị, chuẩn hóa Unicode, chữ thường ("Phường Sài Gòn" và "Sài Gòn" trùng nhau). */
    private static String key(String name) {
        String n = Normalizer.normalize(name.strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        return n.replaceFirst("^(phường|xã|đặc khu) ", "");
    }
}
