import js from '@eslint/js'
import pluginVue from 'eslint-plugin-vue'
import globals from 'globals'

/**
 * 代码规范检查（方案 B：只做魔数限制 + 文件长度两类规则，不引入全量风格检查）。
 * 规则口径见 CONTRIBUTING.md「代码规范检查」一节。
 * 基线的告警数只写在 .github/workflows/ci.yml 的 --max-warnings 一处，这里不记数。
 *
 * 分档策略：
 * - error：新代码必须遵守（魔数限制、max-lines 新增超标，以及推荐集里的正确性规则）
 * - warn：存量基线（max-lines、no-magic-numbers 对清单内文件告警，CI 控制告警数不增长）
 */

/** Vue 预设里的纯格式规则（meta.type 为 layout）：换行、自闭合、缩进一类 */
const vueLayoutRulesOff = Object.fromEntries(
  Object.entries(pluginVue.rules)
    .filter(([, rule]) => rule.meta.type === 'layout')
    .map(([name]) => [`vue/${name}`, 'off'])
)

export default [
  // 全局忽略
  { ignores: ['dist/**', 'node_modules/**'] },

  js.configs.recommended,
  ...pluginVue.configs['flat/recommended'],

  // 预设带进的书写格式规则整体关闭，格式问题不混进魔数/长度的告警基线；
  // 属性顺序、属性名连字符同属书写约定，存量没按它写，一并关闭。
  // 正确性与可维护性类规则（no-v-html、require-explicit-emits 等）保持预设默认。
  {
    rules: {
      ...vueLayoutRulesOff,
      'vue/attributes-order': 'off',
      'vue/attribute-hyphenation': 'off',
    },
  },

  {
    files: ['**/*.{js,vue}'],
    languageOptions: {
      ecmaVersion: 'latest',
      sourceType: 'module',
      // 浏览器全局（window、document、定时器、Web API 等）取自 globals 包
      globals: { ...globals.browser },
      parserOptions: { parser: '@babel/eslint-parser', requireConfigFile: false },
    },
    rules: {
      // ===== 魔数限制 =====
      // 与后端 Checkstyle 口径对齐：豁免常见哨兵值与 HTTP 状态码；
      // 字符串中的数字、组件 prop 默认值等不受约束。
      'no-magic-numbers': ['error', {
        ignore: [-1, 0, 1, 2, 100, 200, 400, 401, 403, 404, 405, 409, 429, 500, 502, 503, 504],
        ignoreArrayIndexes: true,
        ignoreDefaultValues: true,
        enforceConst: true,
      }],

      // ===== 文件长度 =====
      // SFC 三段一体（模板+逻辑+样式），阈值 800 行；存量超标走 warn 基线。
      'max-lines': ['error', {
        max: 800,
        skipBlankLines: true,
        skipComments: true,
      }],

      // Vue SFC 自定义块/模板中的数字字面量，vue-eslint-parser 已作为模板 AST，
      // 上述规则只作用于 script 段——模板内的样式尺寸、栅格列数等布局数字不受约束。

      // 风格类仅做兜底（不展开全量风格治理）
      'no-var': 'error',
      'prefer-const': 'error',
      eqeqeq: ['error', 'smart'],

      // ===== 存量豁免（本项目既有编码习惯，不作为本次治理目标） =====
      // catch (e) {} 静默兜底是项目统一错误处理模式（错误由 axios 拦截器提示）
      'no-unused-vars': ['error', { caughtErrors: 'none', argsIgnorePattern: '^_', varsIgnorePattern: '^_' }],
      // 组件名多词约束与 vue/multi-word-component-names 冲突：页面级 index.vue 命名是项目路由约定
      'vue/multi-word-component-names': 'off',
      // 子组件本地回写 prop（emit 同步模式）在存量组件中大量使用，列入技术债不作为本次规则
      'vue/no-mutating-props': 'off',
      // 布局/动画参数（尺寸、时长、缓动系数）在前端脚本中大量存在，与后端"业务魔数"性质不同：
      // 它们是视觉调参产物、改动频率高、抽常量收益低——魔数规则只约束业务语义数字（翻页大小、
      // 超时秒数、额度数等）。前端按目录粒度豁免布局调参密集的文件，业务文件保持 error。
      'no-useless-escape': 'error',
      'no-empty': ['error', { allowEmptyCatch: true }],
    },
  },

  // 根目录的两个配置文件运行在 Node 里，需要 process 等 Node 全局
  { files: ['vite.config.js', 'eslint.config.js'], languageOptions: { globals: { ...globals.node } } },

  // ===== 魔数规则存量基线（与 max-lines 同策略：warn 基线，重构触达时收敛并移出清单） =====
  // 覆盖当前实测存在 no-magic-numbers 告警的全部存量文件（多为布局调参与动画时长系数），条目数不在这里统计。
  // 清单内文件降为 warn，清单外文件为 error，新文件直接约束；改到清单里的文件时，已没有告警的就移出去。
  {
    files: [
      'src/utils/liquid-theme.js',
      'src/utils/datetime.js',
      'src/utils/recorder.js',
      'src/utils/progress.js',
      'src/utils/aiErrors.js',
      'src/utils/streamRender.js',
      'src/utils/messageSegments.js',
      'src/utils/markdown.js',
      'src/stores/app.js',
      'src/stores/user.js',
      'src/router/index.js',
      'src/layout/index.vue',
      'src/views/dashboard/index.vue',
      'src/views/book/list.vue',
      'src/views/book/category.vue',
      'src/views/book/detail.vue',
      'src/views/user/list.vue',
      'src/views/system/settings.vue',
      'src/views/borrow/list.vue',
      'src/views/borrow/fine.vue',
      'src/views/ai/trace.vue',
      'src/views/ai/chat/useAiChat.js',
      'src/views/ai/chat/labels.js',
      'src/views/ai/chat/voiceRecorder.js',
      'src/views/ai/chat/useVoiceInput.js',
      'src/views/ai/chat/components/VoiceCapture.vue',
      'src/views/ai/chat/components/WelcomeScreen.vue',
      'src/views/ai/chat/components/AuthCard.vue',
      'src/views/ai/chat/components/ChatComposer.vue',
      'src/views/ai/chat/components/AssistantMessage.vue',
      'src/views/knowledge/index.vue',
      'src/views/announcement/list.vue',
      'src/components/ai/AiChatPanel.vue',
      'src/components/ai/AiGenUi.vue',
      'src/components/ai/AiFloatingBall.vue',
      'src/components/ai/AiStatsCharts.vue',
      'src/components/BookTransitionOverlay.vue',
      'src/components/BookFormDialog.vue',
      'src/components/BorrowProcessDialog.vue',
      'src/components/ConversationNav.vue',
      'src/components/RecommendStrip.vue',
    ],
    rules: {
      'no-magic-numbers': ['warn', {
        ignore: [-1, 0, 1, 2, 100, 200, 400, 401, 403, 404, 405, 409, 429, 500, 502, 503, 504],
        ignoreArrayIndexes: true,
        ignoreDefaultValues: true,
        enforceConst: false,
      }],
    },
  },

  // ===== 存量超标基线（warn）：以下文件暂超 800 行（skipBlankLines+skipComments 后实测），
  // 重构触达时拆分组件并把文件从本清单移除。基线告警数在 CI 中锁定不增长。 =====
  {
    files: [
      'src/views/system/settings.vue',
      'src/views/book/list.vue',
      'src/components/ai/AiChatPanel.vue',
      'src/views/dashboard/index.vue',
      'src/views/book/category.vue',
      'src/views/ai/chat/useAiChat.js',
      'src/views/borrow/list.vue',
      'src/components/ai/AiGenUi.vue',
      'src/views/knowledge/index.vue',
    ],
    rules: {
      'max-lines': ['warn', { max: 800, skipBlankLines: true, skipComments: true }],
    },
  },
]
