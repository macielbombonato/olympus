package net.bombonato.olympus.sdk.testapp;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.sdk.manifest.ModuleManifest;
import net.bombonato.olympus.sdk.manifest.ModuleManifestProvider;
import net.bombonato.olympus.sdk.security.RequiresPermission;
import net.bombonato.olympus.sdk.web.ApiProblem;

@SpringBootApplication
public class TestModuleApplication {

    @Bean
    ModuleManifestProvider manifest() {
        return () -> ModuleManifest.builder("notes", "Notes", "1.0.0")
                .description("SDK test module")
                .ui("note")
                .menu("Notes", "menu.notes", "notes", "note", "NOTES_READ")
                .permission("NOTES_READ", "Read notes")
                .permission("NOTES_WRITE", "Write notes")
                .i18n("en", Map.of("menu", Map.of("notes", "Notes")))
                .i18n("pt-BR", Map.of("menu", Map.of("notes", "Notas")))
                .build();
    }

    record NoteView(UUID id, String title, UUID tenantId, UUID createdBy) {
        static NoteView of(Note note) {
            return new NoteView(note.getId(), note.getTitle(), note.getTenantId(), note.getCreatedBy());
        }
    }

    record NoteRequest(String title) {
    }

    @RestController
    @RequestMapping("/notes")
    @RequiresPermission("NOTES_READ")
    static class NoteController {

        private final NoteRepository notes;

        NoteController(NoteRepository notes) {
            this.notes = notes;
        }

        @GetMapping
        public List<NoteView> list() {
            return notes.findAll().stream().map(NoteView::of).toList();
        }

        @GetMapping("/{id}")
        public NoteView get(@PathVariable UUID id) {
            return notes.findById(id).map(NoteView::of).orElseThrow(() -> ApiProblem.notFound("Note"));
        }

        @PostMapping
        @RequiresPermission("NOTES_WRITE")
        public ResponseEntity<NoteView> create(@RequestBody NoteRequest request) {
            return ResponseEntity.status(HttpStatus.CREATED).body(NoteView.of(notes.save(new Note(request.title()))));
        }

        @DeleteMapping("/{id}")
        @RequiresPermission("NOTES_WRITE")
        @Transactional
        public ResponseEntity<Void> delete(@PathVariable UUID id) {
            Note note = notes.findById(id).orElseThrow(() -> ApiProblem.notFound("Note"));
            notes.delete(note);
            return ResponseEntity.noContent().build();
        }
    }
}
