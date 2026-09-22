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
@Table(name = "group_room_mappings"
, uniqueConstraints = {
        @UniqueConstraint(name = "uq_contest_id_group_name_room_id", columnNames = {"contest_id", "group_name", "room_id"})
    }
)
public class GroupRoomMapping {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "contest_id", nullable = false)
    private Long contestId;

    @Column(name = "group_name", length = 100, nullable = false)
    private String groupName;

    @Column(name = "room_id", nullable = false)
    private Long roomId;

}
