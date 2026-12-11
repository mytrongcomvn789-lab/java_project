package com.smartdrone.domain.entity;

import java.util.concurrent.atomic.AtomicLong;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import jakarta.persistence.PostPersist;
import jakarta.persistence.PostRemove;
import jakarta.persistence.PostUpdate;

/**
 * Số phiên bản của dữ liệu ảnh hưởng đến đường bay (trạm và vùng cấm bay). Gắn vào entity bằng
 * {@code @EntityListeners}: mỗi lần thêm/sửa/xóa thì tăng, để bộ nhớ đệm của AirspaceService biết phải đọc lại.
 */
public class AirspaceChanges {
    private static final AtomicLong VERSION = new AtomicLong();

    public static long version() { return VERSION.get(); }

    @PostPersist
    @PostUpdate
    @PostRemove
    public void changed(Object entity) {
        VERSION.incrementAndGet();
        // Tăng thêm lần nữa khi giao dịch kết thúc: luồng khác có thể vừa đọc dữ liệu cũ trước lúc commit.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) { VERSION.incrementAndGet(); }
            });
        }
    }
}
