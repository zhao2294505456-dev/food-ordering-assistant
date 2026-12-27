package com.project.platform.controller;

import com.project.platform.config.Result;
import com.project.platform.dto.GroupSelectionRequest;
import com.project.platform.mapper.UserMapper;
import com.project.platform.service.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.*;

@RestController
@RequestMapping("/member/group-orders/{id}/items")
public class GroupSelectionController {
    private final GroupSelectionService service;
    private final UserMapper users;
    private final BillOcrService ocr;
    private final AssistantVisionClient vision;

    public GroupSelectionController(GroupSelectionService service, UserMapper users,
                                    BillOcrService ocr, AssistantVisionClient vision) {
        this.service = service;
        this.users = users;
        this.ocr = ocr;
        this.vision = vision;
    }

    @PostMapping public Result create(@PathVariable String id, @RequestBody GroupSelectionRequest.Item body, HttpServletRequest request) {
        return Result.success(service.save(id, userId(request), null, body));
    }
    @PutMapping("/{itemId}") public Result update(@PathVariable String id, @PathVariable String itemId, @RequestBody GroupSelectionRequest.Item body, HttpServletRequest request) {
        return Result.success(service.save(id, userId(request), itemId, body));
    }
    @DeleteMapping("/{itemId}") public Result delete(@PathVariable String id, @PathVariable String itemId, @RequestParam Integer version, HttpServletRequest request) {
        return Result.success(service.delete(id, userId(request), itemId, version));
    }

    @PostMapping("/recognize")
    public Result recognize(@PathVariable String id, @RequestParam("file") MultipartFile file, HttpServletRequest request) {
        Integer uid = userId(request);
        service.requireEditable(id, uid);
        byte[] png = GroupBillScreenshotService.normalize(file);
        var aiItems = vision.recognizeSelection(png);
        if (aiItems.isPresent()) {
            service.requireEditable(id, uid);
            return Result.success(Map.of(
                "items", aiItems.get(),
                "mode", "DEEPSEEK",
                "warnings", List.of(
                    "已通过 DeepSeek 识别截图中的已选餐品（选餐阶段无需填价格，最终以实付截图为准）。",
                    "请核对菜名、口味和数量后再加入；提交后只代表选餐意向，不是支付。"
                )
            ));
        }
        var localItems = ocr.recognizeSelectionPng(png);
        service.requireEditable(id, uid);
        List<String> warnings = new ArrayList<>();
        if (vision.configured()) {
            warnings.add("DeepSeek 视觉识别暂不可用，已切换本地 OCR；如识别不完整可直接手动填写菜名和数量。");
        } else {
            warnings.add("当前使用本地 OCR 识别（配置 DEEPSEEK_API_KEY 后可开启更精准的视觉识图）。");
        }
        warnings.add("选餐阶段无需识别或填写价格，请核对餐品名称、规格和数量后加入。");
        return Result.success(Map.of("items", localItems, "mode", "LOCAL", "warnings", warnings));
    }

    @ExceptionHandler(IllegalArgumentException.class) public Result invalid(IllegalArgumentException error) { return Result.error("422", error.getMessage()); }
    @ExceptionHandler(HttpMessageNotReadableException.class) public Result malformed() { return Result.error("422", "餐品数据格式有误，请检查数量和单价"); }
    private Integer userId(HttpServletRequest request) {
        Integer id = (Integer) request.getAttribute("adminId");
        var user = id == null ? null : users.selectById(id);
        if (user == null || !user.getUsername().equals(request.getAttribute("username")) || "禁用".equals(user.getStatus())) throw new IllegalArgumentException("请使用有效的用户账号登录");
        return id;
    }
}
