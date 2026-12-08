package com.smartdrone.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

// Một quyền chức năng (vd ACCOUNT_MANAGE). Danh mục quyền được nạp bởi AccessSettingsSeeder.
@Entity
@Table(name = "permissions")
public class Permission {

    @Id
    @Column(length = 60)
    private String code;

    @org.hibernate.annotations.Nationalized // tên nhóm và nhãn là tiếng Việt: cần nvarchar trên SQL Server
    @Column(name = "group_name", nullable = false, length = 80)
    private String groupName;

    @org.hibernate.annotations.Nationalized
    @Column(nullable = false, length = 150)
    private String label;

    protected Permission() { }

    public Permission(String code, String groupName, String label) {
        this.code = code;
        this.groupName = groupName;
        this.label = label;
    }

    public String getCode() { return code; }
    public String getGroupName() { return groupName; }
    public String getLabel() { return label; }

    /** Cập nhật tên nhóm và nhãn theo danh mục quyền; trả true nếu có thay đổi. */
    public boolean relabel(String groupName, String label) {
        if (groupName.equals(this.groupName) && label.equals(this.label)) return false;
        this.groupName = groupName;
        this.label = label;
        return true;
    }

    /** Hai quyền bằng nhau khi cùng mã quyền. */
    @Override
    public boolean equals(Object o) {
        return o instanceof Permission p && code.equals(p.code);
    }

    /** Mã băm theo mã quyền, khớp với equals. */
    @Override
    public int hashCode() { return code.hashCode(); }
}
