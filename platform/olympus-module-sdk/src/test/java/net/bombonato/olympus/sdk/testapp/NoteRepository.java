package net.bombonato.olympus.sdk.testapp;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface NoteRepository extends JpaRepository<Note, UUID> {

    @Modifying
    @Query("update Note n set n.title = :title")
    int renameAll(String title);

    @Modifying
    @Query("delete from Note n")
    int deleteEverything();
}
