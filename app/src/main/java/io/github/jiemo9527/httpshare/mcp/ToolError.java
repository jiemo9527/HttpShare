package io.github.jiemo9527.httpshare.mcp;

/** MCP 工具执行失败（参数不对、越界、文件不存在等）：作为工具结果 isError 返回，不是协议错误。 */
public final class ToolError extends RuntimeException {

    public ToolError(String message) {
        super(message);
    }
}
