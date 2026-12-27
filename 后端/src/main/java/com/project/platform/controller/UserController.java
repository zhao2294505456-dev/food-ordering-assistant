package com.project.platform.controller;

import com.github.pagehelper.PageInfo;
import com.project.platform.config.Result;
import com.project.platform.dto.AvatarDTO;
import com.project.platform.entity.User;
import com.project.platform.service.UserService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 普通用户接口
 */
@RestController
@RequestMapping("/user")
public class UserController {
    @Resource
    private UserService userService;

    /**
     * 分页查询
     */
    @GetMapping("page")
    public Result page(User user, @RequestParam(defaultValue = "1") Integer pageNum, @RequestParam(defaultValue = "10") Integer pageSize) {
        PageInfo<User> pageInfo = userService.page(user, pageNum, pageSize);
        return Result.success(pageInfo);
    }

    /**
     * 根据id查询
     */
    @GetMapping("selectById/{id}")
    public Result selectById(@PathVariable("id") Integer id) {
        User entity = userService.selectById(id);
        return Result.success(entity);
    }

    /**
     * 列表
     */
    @GetMapping("list")
    public Result list(User user) {
        return Result.success(userService.list(user));
    }

    /**
     * 新增
     */
    @PostMapping("add")
    public Result add(@RequestBody User entity) {
        try {
            userService.insert(entity);
            return Result.success();
        } catch (Exception e) {
            return Result.error("新增失败：" + e.getMessage());
        }
    }

    /**
     * 更新
     */
    @PutMapping("update")
    public Result update(@RequestBody User entity) {
        userService.updateById(entity);
        return Result.success();
    }

    /**
     * 批量删除
     */
    @DeleteMapping("delBatch")
    public Result delBatch(@RequestBody List<Integer> ids) {
        userService.removeByIds(ids);
        return Result.success();
    }


    public record ProfileView(Integer id, String username, String nickname, String avatarUrl,
                              String gender, String birthday, String provinceCode,
                              String cityCode, String countyCode) {
        static ProfileView of(User user) {
            return new ProfileView(user.getId(), user.getUsername(), user.getNickname(),
                    user.getAvatarUrl(), user.getGender(), user.getBirthday(),
                    user.getProvinceCode(), user.getCityCode(), user.getCountyCode());
        }
    }

    public record ProfileEdit(String nickname, String avatarUrl, String gender, String birthday,
                              String provinceCode, String cityCode, String countyCode) {
        User changes(Integer id) {
            User user = new User();
            user.setId(id);
            user.setNickname(nickname);
            user.setAvatarUrl(avatarUrl);
            user.setGender(gender);
            user.setBirthday(birthday);
            user.setProvinceCode(provinceCode);
            user.setCityCode(cityCode);
            user.setCountyCode(countyCode);
            return user;
        }
    }

    private User currentMember(HttpServletRequest request) {
        if (!"USER".equals(request.getAttribute("role")) ||
                !(request.getAttribute("adminId") instanceof Integer id)) return null;
        User user = userService.selectById(id);
        return user != null && !"禁用".equals(user.getStatus()) &&
                java.util.Objects.equals(user.getUsername(), request.getAttribute("username")) ? user : null;
    }

    @GetMapping("/info")
    public Result getInfo(HttpServletRequest request) {
        User user = currentMember(request);
        return user == null ? Result.error("403", "请使用有效用户账号") : Result.success(ProfileView.of(user));
    }

    @PutMapping("AppUpdate")
    public Result updateProfile(@RequestBody ProfileEdit edit, HttpServletRequest request) {
        User user = currentMember(request);
        if (user == null) return Result.error("403", "请使用有效用户账号");
        if (edit.nickname() == null && edit.avatarUrl() == null && edit.gender() == null &&
                edit.birthday() == null && edit.provinceCode() == null &&
                edit.cityCode() == null && edit.countyCode() == null)
            return Result.error("422", "请提供可编辑的个人资料");
        userService.updateById(edit.changes(user.getId()));
        return Result.success(ProfileView.of(userService.selectById(user.getId())));
    }
}