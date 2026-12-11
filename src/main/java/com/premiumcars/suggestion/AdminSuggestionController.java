package com.premiumcars.suggestion;

import java.security.Principal;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.premiumcars.suggestion.SuggestionDtos.Suggestions;

/** The cars worth posting, per source site (admin panel). */
@RestController
@RequestMapping("/api/admin/suggestions")
public class AdminSuggestionController {

    private final SuggestionService service;

    public AdminSuggestionController(SuggestionService service) {
        this.service = service;
    }

    @GetMapping
    public Suggestions list() {
        return service.list();
    }

    @PostMapping("/refresh")
    public Suggestions refresh() {
        service.refresh();
        return service.list();
    }

    @PostMapping("/{carId}/dismiss")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void dismiss(@PathVariable long carId, Principal principal) {
        service.dismiss(carId, principal == null ? null : principal.getName());
    }
}
