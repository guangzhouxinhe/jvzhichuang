package com.antshorttv.freecreation;

import com.antshorttv.common.*;
import com.antshorttv.security.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@com.antshorttv.rbac.RequirePermission("MENU:FREE_CREATION")
@RestController
@RequestMapping("/api/free-canvases")
public class FreeCanvasController {
    private final FreeCanvasService boards;
    private final FreeCreationService creations;
    public FreeCanvasController(FreeCanvasService boards,FreeCreationService creations) {
        this.boards=boards; this.creations=creations;
    }
    private TenantContext user(HttpServletRequest request) {
        return creations.authorize(TenantRequestSupport.tenantId(request));
    }
    @GetMapping public ApiResponse<?> list(HttpServletRequest r,@RequestParam(defaultValue="false") boolean trash) {
        return ApiResponse.success(boards.list(user(r),trash));
    }
    @PostMapping public ApiResponse<?> create(HttpServletRequest r,@RequestBody JsonNode body) {
        return ApiResponse.success(boards.create(user(r),body.path("name").textValue()));
    }
    @GetMapping("/{id}") public ApiResponse<?> open(HttpServletRequest r,@PathVariable long id) {
        return ApiResponse.success(boards.open(user(r),id));
    }
    @PutMapping("/{id}") public ApiResponse<?> edit(HttpServletRequest r,@PathVariable long id,@Valid @RequestBody FreeCanvasService.Fields fields) {
        return ApiResponse.success(boards.edit(user(r),id,fields));
    }
    @PutMapping("/{id}/document") public ApiResponse<?> save(HttpServletRequest r,@PathVariable long id,@Valid @RequestBody FreeCanvasService.Save body) {
        return ApiResponse.success(boards.save(user(r),id,body));
    }
    @PostMapping("/{id}/trash") public ApiResponse<?> trash(HttpServletRequest r,@PathVariable long id,@RequestParam boolean deleted,@RequestParam long revision) {
        boards.trash(user(r),id,deleted,revision);
        return ApiResponse.ok();
    }
    @PostMapping("/{id}/copy") public ApiResponse<?> copy(HttpServletRequest r,@PathVariable long id,@RequestBody(required=false) JsonNode draft) {
        return ApiResponse.success(boards.copy(user(r),id,draft));
    }
    @PostMapping("/{id}/assets") public ApiResponse<?> bind(HttpServletRequest r,@PathVariable long id,@Valid @RequestBody FreeCanvasService.Upload body) {
        return ApiResponse.success(boards.bind(user(r),id,body));
    }
    @PostMapping("/{id}/outputs/{output}") public ApiResponse<?> importOutput(HttpServletRequest r,@PathVariable long id,@PathVariable long output) {
        return ApiResponse.success(boards.importOutput(user(r),id,output));
    }
    @PutMapping("/assets/{id}/favorite") public ApiResponse<?> favorite(HttpServletRequest r,@PathVariable long id,@RequestParam boolean value) {
        boards.favorite(user(r),id,value);
        return ApiResponse.ok();
    }
    @GetMapping("/assets") public ApiResponse<?> assets(HttpServletRequest r) {
        return ApiResponse.success(boards.assets(user(r)));
    }
    @GetMapping("/assets/{id}") public ApiResponse<?> preview(HttpServletRequest r,@PathVariable long id) {
        return ApiResponse.success(boards.preview(user(r),id));
    }
    @GetMapping("/{id}/versions") public ApiResponse<?> versions(HttpServletRequest r,@PathVariable long id) {
        return ApiResponse.success(boards.versions(user(r),id));
    }
    @PostMapping("/{id}/versions") public ApiResponse<?> snapshot(HttpServletRequest r,@PathVariable long id,@RequestBody JsonNode body) {
        boards.snapshot(user(r),id,body.path("name").textValue());
        return ApiResponse.ok();
    }
    @PostMapping("/{id}/versions/{version}/restore") public ApiResponse<?> restore(HttpServletRequest r,@PathVariable long id,@PathVariable long version,@RequestParam long revision) {
        return ApiResponse.success(boards.restore(user(r),id,version,revision));
    }
}
