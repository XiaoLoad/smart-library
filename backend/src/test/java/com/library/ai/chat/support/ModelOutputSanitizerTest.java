package com.library.ai.chat.support;

import com.library.ai.tools.AdminTools;
import com.library.ai.tools.CommonTools;
import com.library.ai.tools.ReaderBookListTools;
import com.library.ai.tools.ReaderTools;
import dev.langchain4j.agent.tool.Tool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 模型输出消毒的单测：工具名清单与工具类上登记的 @Tool 方法保持一致。
 * <p>
 * 清单靠手工维护，新增工具时漏登记不会有任何报错——模型漏写进正文的那个工具调用语句
 * 会原样留给用户。这里按注解逐个核对，漏登记直接挂测试。
 */
class ModelOutputSanitizerTest {

    /** 对话里按角色注册的三个工具类（见 AiService#chat），与模型实际能调用的工具一致 */
    private static final List<Class<?>> TOOL_CLASSES = List.of(
            CommonTools.class, ReaderTools.class, ReaderBookListTools.class, AdminTools.class);

    /** 工具类上用 @Tool 登记的方法名（注解没有显式命名时，工具名就是方法名） */
    private static List<String> registeredToolNames() {
        List<String> names = new ArrayList<>();
        for (Class<?> toolClass : TOOL_CLASSES) {
            for (Method method : toolClass.getDeclaredMethods()) {
                Tool tool = method.getAnnotation(Tool.class);
                if (tool != null) {
                    names.add(tool.name().isBlank() ? method.getName() : tool.name());
                }
            }
        }
        return names;
    }

    @Test
    @DisplayName("工具名清单覆盖全部已注册的工具：每个工具的调用语句都能被剔除")
    void toolNamesCoverEveryRegisteredTool() {
        List<String> names = registeredToolNames();

        assertThat(names).isNotEmpty();
        for (String name : names) {
            assertThat(ModelOutputSanitizer.stripToolCallArtifacts(name + "(keyword=\"哲学\")"))
                    .as("工具 %s 没登记进消毒用的工具名清单", name)
                    .isEmpty();
        }
    }

    @Test
    @DisplayName("补登记的四个工具：独立成行的调用语句被剔除，前后正文保留")
    void lateRegisteredToolsAreStripped() {
        String text = "先为你推荐几本书。\nrecommendBooks(genre=\"哲学\")\n再生成一份书单。\n"
                + "generateBookList(theme=\"入门\")\n以上。";

        assertThat(ModelOutputSanitizer.stripToolCallArtifacts(text))
                .isEqualTo("先为你推荐几本书。\n再生成一份书单。\n以上。");
        assertThat(ModelOutputSanitizer.stripToolCallArtifacts("adminUrgeOverdue(days=30)")).isEmpty();
        assertThat(ModelOutputSanitizer.stripToolCallArtifacts("adminCounterProcessBatch(items=[])")).isEmpty();
    }

    @Test
    @DisplayName("围栏代码块：内容是工具调用的整块剔除，与工具无关的代码块原样保留")
    void fencedBlockWithToolCallIsRemoved() {
        String sql = "```sql\nSELECT 1\n```";
        String call = "```\nadminUrgeOverdue(days=30)\n```";

        assertThat(ModelOutputSanitizer.stripToolCallArtifacts("查询如下：\n\n" + sql)).contains(sql);
        assertThat(ModelOutputSanitizer.stripToolCallArtifacts("正在处理：\n\n" + call + "\n\n完成。"))
                .isEqualTo("正在处理：\n\n完成。");
    }
}
