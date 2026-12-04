package com.flowgo.module.ticket.grab;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("抢单结果枚举")
class GrabResultTest {

    @Test
    @DisplayName("只有 SUCCESS 算成功")
    void onlySuccessIsSuccess() {
        for (GrabResult r : GrabResult.values()) {
            assertEquals(r == GrabResult.SUCCESS, r.isSuccess(), r.name());
        }
    }

    @Test
    @DisplayName("业务码不重复")
    void codesAreUnique() {
        Set<Integer> seen = new HashSet<>();
        for (GrabResult r : GrabResult.values()) {
            assertTrue(seen.add(r.code()), "重复的业务码 " + r.code() + " 来自 " + r.name());
        }
    }

    @Test
    @DisplayName("除 SUCCESS 外，任何结果都不能用码 0")
    void onlySuccessMayUseZero() {
        // 这条不是形式主义：Result.ok 用 0 表示成功，前端只认 0。
        // 一旦某个失败结果拿到 0，它就是「失败被当成抢到了」，
        // 而且是压测里最难发现的一类 bug —— 统计里显示成功数偏高，但没有对应的 DB 记录。
        Arrays.stream(GrabResult.values())
                .filter(r -> r != GrabResult.SUCCESS)
                .forEach(r -> assertTrue(r.code() != 0, r.name() + " 不能用码 0，会和成功混淆"));
        assertEquals(0, GrabResult.SUCCESS.code());
    }

    @Test
    @DisplayName("每个结果都有非空提示语")
    void everyResultHasMessage() {
        Arrays.stream(GrabResult.values()).forEach(r ->
                assertFalse(r.message().isBlank(), r.name() + " 缺少提示语"));
    }
}