package com.cart;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Optional;

// no CartItemRepository: items are saved and deleted through Cart.items (cascade + orphanRemoval)
@Repository
public interface CartRepository extends JpaRepository<Cart, Long> {

    Optional<Cart> findByUserId(Long userId);

    Optional<Cart> findByGuestTokenHash(String guestTokenHash);

    // SELECT ... FOR UPDATE, for the merge. second tab waits here until the first one commits
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Cart c WHERE c.guestTokenHash = :guestTokenHash")
    Optional<Cart> findByGuestTokenHashForUpdate(String guestTokenHash);
}
