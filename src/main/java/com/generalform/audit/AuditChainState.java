package com.generalform.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "audit_chain_state")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class AuditChainState {

    @Id
    @Column(nullable = false)
    private Integer id;

    @Column(name = "last_hash", length = 64)
    private String lastHash;

    @Column(name = "last_index", nullable = false)
    private Long lastIndex;
}
