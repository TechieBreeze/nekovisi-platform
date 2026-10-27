package com.contesthelper.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.LocalDateTime;
import java.util.*;


@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@Table(name = "contest_accounts"
, uniqueConstraints = {
        @UniqueConstraint(name = "uq_contest_id_username_account_type", columnNames = {"contest_id", "username", "account_type"}),
        @UniqueConstraint(name = "uq_contest_registration_account_type", columnNames = {"contest_id", "registration_id", "account_type"})
    }
)
public class ContestAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "contest_id", nullable = false)
    private Long contestId;

    @Column(name = "registration_id")
    private Long registrationId;

    @Column(name = "seat_assignment_id")
    private Long seatAssignmentId;

    @Column(name = "account_type", length = 20, nullable = false)
    private String accountType = "contest";

    @Column(name = "username", length = 100, nullable = false)
    private String username;

    @Column(name = "password", length = 100, nullable = false)
    private String password;

    @Column(name = "display_name", length = 200, nullable = false)
    private String displayName = "";

    @Column(name = "push_status", length = 20, nullable = false)
    private String pushStatus = "pending";

    @Column(name = "push_error", length = 500)
    private String pushError;

    @Column(name = "pushed_at")
    private LocalDateTime pushedAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

}
