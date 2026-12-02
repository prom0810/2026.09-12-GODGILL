package com.safewalk.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.time.LocalDate;

/**
 * 앱 사용자 계정 (DB 설계서의 USER 엔티티. 테이블명은 Postgres 예약어 회피를 위해 users).
 *
 * phone은 "010-1234-5678" 형태로 정규화된 값이 저장되며, 탈퇴하지 않은 사용자 사이에서 중복될 수 없다
 * (코드 검사: {@link com.safewalk.auth.AuthService}, DB: users.phone UNIQUE 제약).
 * 보호자 목록은 {@link com.safewalk.guardian.Guardian}(guardian 테이블, N:1)에서 관리한다.
 */
@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    private Long userId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_type_id", nullable = false)
    private UserType userType;

    @Column(name = "name", nullable = false, length = 50)
    private String name = "";

    @Column(name = "email", nullable = false, unique = true, length = 255)
    private String email = "";

    @Column(name = "password", nullable = false, length = 255)
    private String password = "";

    @Column(name = "phone", nullable = false, length = 20)
    private String phone = "";

    @Column(name = "birth_date")
    private LocalDate birthDate;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    @Column(name = "deleted_at")
    private OffsetDateTime deletedAt;

    /**
     * 관리자 여부. 회원가입·앱에서는 바꿀 수 없고 DB(Supabase)에서 직접 켠다.
     * 관리자는 위험구역 등록·수정과 제보 승인·반려를 할 수 있다.
     */
    @Column(name = "is_admin", nullable = false)
    private boolean admin;

    /** JPA 전용 기본 생성자 */
    protected User() {
    }

    public User(UserType userType, String name, String email, String password, String phone) {
        this.userType = userType;
        this.name = name;
        this.email = email;
        this.password = password;
        this.phone = phone;
        this.createdAt = OffsetDateTime.now();
    }

    public Long getUserId() {
        return userId;
    }

    public LocalDate getBirthDate() {
        return birthDate;
    }

    public void setBirthDate(LocalDate birthDate) {
        this.birthDate = birthDate;
    }

    public UserType getUserType() {
        return userType;
    }

    public void setUserType(UserType userType) {
        this.userType = userType;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public boolean isAdmin() {
        return admin;
    }

    public OffsetDateTime getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(OffsetDateTime deletedAt) {
        this.deletedAt = deletedAt;
    }
}
