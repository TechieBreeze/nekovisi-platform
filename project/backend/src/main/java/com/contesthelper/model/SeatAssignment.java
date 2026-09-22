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
@Table(name = "seat_assignments"
, uniqueConstraints = {
        @UniqueConstraint(name = "uq_contest_id_registration_id", columnNames = {"contest_id", "registration_id"}),
        @UniqueConstraint(name = "uq_contest_id_seat_id", columnNames = {"contest_id", "seat_id"})
    }
)
public class SeatAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "contest_id", nullable = false)
    private Long contestId;

    @Column(name = "registration_id")
    private Long registrationId;

    @Column(name = "seat_id")
    private Long seatId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

}
