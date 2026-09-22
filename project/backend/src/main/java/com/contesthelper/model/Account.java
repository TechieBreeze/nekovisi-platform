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
@Table(name = "accounts"
)
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "batch_id", nullable = false)
    private Long batchId;

    @Column(name = "registration_id")
    private Long registrationId;

    @Column(name = "username", length = 100, nullable = false)
    private String username;

    @Column(name = "password", length = 100, nullable = false)
    private String password;

    @Column(name = "display_name", length = 200, nullable = false)
    private String displayName = "";

    @Column(name = "status", length = 20, nullable = false)
    private String status = "pending";

    @Column(name = "oj_config_id")
    private Long ojConfigId;

    @Column(name = "push_error", length = 500)
    private String pushError;

    @Column(name = "pushed_at")
    private LocalDateTime pushedAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

}
