package com.wedding.service.tool;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

// 一次对话里的工具调用记录。
//
// 为什么单独放一个:工具是由模型"调"的,不是我们在代码里调用的,
// 想把它记进 trace、落进 t_agent_tool_log,就得让工具对象持有这个记录器。
@Data
public class ToolRecorder {

    private final List<Call> calls = new ArrayList<>();

    public void record(String name, String args, String digest, long ms, boolean success) {
        Call c = new Call();
        c.setName(name);
        c.setArgs(args);
        c.setDigest(digest);
        c.setMs(ms);
        c.setSuccess(success);
        calls.add(c);
    }

    @Data
    public static class Call {
        private String name;
        private String args;
        private String digest;
        private long ms;
        private boolean success;
    }
}
