package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.RandomUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.LoginFormDTO;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.User;
import com.hmdp.mapper.UserMapper;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RegexUtils;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.servlet.http.HttpSession;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
@Slf4j
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {

    @Override
    public Result sendCode(String phone, HttpSession session) {
        // 发送短信验证码并保存验证码
        if (RegexUtils.isPhoneInvalid(phone)){
            return Result.fail("手机号格式无效");
        }
        //生成验证码
        String code = RandomUtil.randomString(6);
        log.info("发送验证码：{}给{}", code, phone);
        session.setAttribute("code", code);
        return Result.ok();
    }

    @Override
    public Result login(LoginFormDTO loginForm, HttpSession session) {
        //获取号码
        String phone = loginForm.getPhone();
        String code = loginForm.getCode();

        //校验手机号码和验证码
        if (RegexUtils.isPhoneInvalid(phone) || code == null) {
            return Result.fail("手机号格式无效或验证码为空");
        }
        String sessionCode = (String) session.getAttribute("code");

        if(! code.equals(sessionCode)){
            return Result.fail("验证码错误");
        }

        //在用户表中查询该用户
        User user = query().eq("phone", phone).one();

        //如果不存在则创建
        if (user == null){
            user=createNewUser(phone);
        }

        return Result.ok();
    }



    @Override
    public User getUser() {
        UserDTO userDTO=UserHolder.getUser();
        User user=new User();
        BeanUtil.copyProperties(userDTO,user);
        return user;
    }

    /**
     * 创建新用户
     * @param phone
     * @return
     */
    private User createNewUser(String phone) {
        User user = new User();
        user.setPhone(phone);
        user.setNickName(SystemConstants.USER_NICK_NAME_PREFIX + RandomUtil.randomString(10));
        save(user);
        return user;
    }
}



















