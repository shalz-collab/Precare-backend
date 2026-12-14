package com.precare.auth;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Spring Data repositories for the auth feature. */
public final class Repositories {

    private Repositories() {
    }

    public interface UserRepository extends JpaRepository<User, Long> {
        Optional<User> findByEmail(String email);

        Optional<User> findByPublicId(String publicId);

        boolean existsByEmail(String email);
    }

    public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {
        Optional<RefreshToken> findByTokenHash(String tokenHash);

        @Modifying
        @Query("update RefreshToken t set t.revoked = true where t.userId = :userId and t.revoked = false")
        int revokeAllForUser(@Param("userId") Long userId);

        @Modifying
        @Query("delete from RefreshToken t where t.expiresAt < :cutoff")
        int deleteExpired(@Param("cutoff") Instant cutoff);
    }

    public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {
        Optional<PasswordResetToken> findByTokenHash(String tokenHash);

        Optional<PasswordResetToken> findFirstByUserIdAndUsedFalseOrderByCreatedAtDesc(Long userId);

        List<PasswordResetToken> findByUserIdAndUsedFalse(Long userId);
    }

    public interface EmergencyContactRepository extends JpaRepository<EmergencyContact, Long> {
        List<EmergencyContact> findByUserIdOrderByPrimaryDescCreatedAtDesc(Long userId);

        @Modifying
        @Query("update EmergencyContact c set c.primary = false where c.userId = :userId")
        int clearPrimary(@Param("userId") Long userId);
    }
}
