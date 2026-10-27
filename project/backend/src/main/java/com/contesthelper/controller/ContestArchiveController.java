package com.contesthelper.controller;

import com.contesthelper.service.ContestArchiveService;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/contests/{contestId}/archive")
public class ContestArchiveController {
    private final ContestArchiveService archives;
    public ContestArchiveController(ContestArchiveService archives) { this.archives = archives; }

    @GetMapping
    public Map<String, Object> read(@PathVariable Long contestId) { return archives.read(contestId); }
}
