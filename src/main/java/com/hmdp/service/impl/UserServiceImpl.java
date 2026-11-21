package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.lang.UUID;
import cn.hutool.core.util.RandomUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.LoginFormDTO;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.User;
import com.hmdp.mapper.UserMapper;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RegexUtils;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.BitFieldSubCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.servlet.http.HttpSession;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;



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

    //spring data redis,spring集成,spring自动创建stringredisremplate对象
    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 发送验证码
     * @param phone
     * @param session
     * @return
     */
    @Override
    public Result sendCode(String phone, HttpSession session) {
       /* // 发送短信验证码并保存验证码
        if (RegexUtils.isPhoneInvalid(phone)){
            return Result.fail("手机号格式无效");
        }
        //生成验证码
        String code = RandomUtil.randomString(6);
        log.info("发送验证码：{}给{}", code, phone);
        session.setAttribute("code", code);
        return Result.ok();*/

        // 发送短信验证码并保存验证码
        if (RegexUtils.isPhoneInvalid(phone)){
            return Result.fail("手机号格式无效");
        }
        //生成验证码
        String code = RandomUtil.randomString(6);
        log.info("发送验证码：{}给{}", code, phone);

        //存储到redis中
        stringRedisTemplate.opsForValue().set(RedisConstants.LOGIN_CODE_KEY+phone,code,5, TimeUnit.MINUTES);

        return Result.ok();
    }

    /**
     * 登录
     * @param loginForm
     * @param session
     * @return
     */
    @Override
    public Result login(LoginFormDTO loginForm, HttpSession session) {
       /* //获取号码，session版本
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
        session.setAttribute("user", BeanUtil.copyProperties(user, UserDTO.class));
        return Result.ok();*/

        //获取号码
        String phone = loginForm.getPhone();
        String code = loginForm.getCode();

        //校验手机号码和验证码
        if (RegexUtils.isPhoneInvalid(phone) || code == null) {
            return Result.fail("手机号格式无效或验证码为空");
        }

        //redis中取出code
        String cacheCode = stringRedisTemplate.opsForValue().get(RedisConstants.LOGIN_CODE_KEY+phone);
        if(cacheCode == null || !code.equals(cacheCode)){
            return Result.fail("验证码错误");
        }

        //在用户表中查询该用户
        User user = query().eq("phone", phone).one();

        //如果不存在则创建
        if (user == null){
            user=createNewUser(phone);
        }
        //session.setAttribute("user", BeanUtil.copyProperties(user, UserDTO.class));
        //登录成功，返回token,然后用登录令牌token当作键值对的键
        //生成token,作为key
        String token = UUID.randomUUID(true).toString();
        //将user对象转换成map存储
        UserDTO userDTO= BeanUtil.copyProperties(user,UserDTO.class);
        //编译之后不知道是string类型，要运行才知道
        Map<String,Object> usermap=BeanUtil.beanToMap(userDTO,new HashMap<>(), CopyOptions.create().setIgnoreNullValue(true)
                .setFieldValueEditor((fieldname,fildvalue)->fildvalue.toString()));
        //存储到redis中
        stringRedisTemplate.opsForHash().putAll(RedisConstants.LOGIN_USER_KEY+token,usermap);
        //设置有效期,先注销
        stringRedisTemplate.expire(RedisConstants.LOGIN_USER_KEY+token,30,TimeUnit.MINUTES);
        //返回的token会被放在authorization中
        return Result.ok(token);
    }



    @Override
    public UserDTO getUser() {
        UserDTO userDTO=UserHolder.getUser();
        return userDTO;
    }

    /**
     * 签到功能
     * @return
     */
    @Override
    public Result sign() {
        Long userId = UserHolder.getUser().getId();
        DateTimeFormatter formatter=DateTimeFormatter.ofPattern("yyyyMM");
        LocalDateTime now=LocalDateTime.now();
        String suffix=now.format(formatter);
        String key=RedisConstants.USER_SIGN_KEY+userId+":"+suffix;

       //获取今天在这个月的第几天
        int day = now.getDayOfMonth();

        //存入redis,其它会自动补齐
        stringRedisTemplate.opsForValue().setBit(key,day-1,true);
        return Result.ok();

    }

    /**
     * 签到统计
     * @return
     */
    @Override
    public Result signCount() {
        Long userId = UserHolder.getUser().getId();
        DateTimeFormatter formatter=DateTimeFormatter.ofPattern("yyyyMM");
        LocalDateTime now=LocalDateTime.now();
        String suffix=now.format(formatter);
        String key=RedisConstants.USER_SIGN_KEY+userId+":"+suffix;

        //获取今天在这个月的第几天
        int day = now.getDayOfMonth();

        //从最后一天统计，然后右移，做位运算，bitfield key get u14 0,返回十进制数
        List<Long> longs = stringRedisTemplate.opsForValue().bitField(key, BitFieldSubCommands.create()
                .get(BitFieldSubCommands.BitFieldType.unsigned(day)).valueAt(0)
        );
        
        if (longs==null || longs.isEmpty()){
            return Result.ok(0);
        }

        Long num = longs.get(0);
        if (num==null){
            return Result.ok(0);
        }
        int count=0;
        //计算，位运算会自动转化成二进制,或运算
        while (true){
            if ((num & 1)==0){
               break;
            }
            count++;
            num>>>=1;
        }
        return Result.ok(count);
    }

    /**
     * 登出
     * @param token
     * @return
     */
    @Override
    public Result logout(String token) {
        stringRedisTemplate.delete(RedisConstants.LOGIN_USER_KEY + token);
        return Result.ok();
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



















