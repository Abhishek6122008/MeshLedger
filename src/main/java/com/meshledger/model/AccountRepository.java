package com.meshledger.model;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface AccountRepository extends JpaRepository<Account, String> {

    /**
     * Locks these accounts' rows (SELECT ... FOR UPDATE) in VPA order. Every payment takes its locks in the
     * same order, so two payments on the same accounts queue instead of deadlocking.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.vpa in ?1 order by a.vpa")
    List<Account> lockInOrder(Collection<String> vpas);
}
