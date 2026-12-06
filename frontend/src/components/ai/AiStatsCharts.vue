<!--
  统计看板的图表渲染器（AiGenUi 的 stats_dashboard 用）
  · 接收父组件从快照里整理好的图表清单，每张图一个标题 + 一块画布
  · echarts 按需异步加载，不进主包
  · 挂载即绘制：数据卡片都是带着现成快照挂载的，只靠 watch 的话图永远出不来
  · 跟随明暗主题与容器尺寸（窗口缩放、会话栏展开收起）
-->
<template>
  <div ref="rootEl" class="gi-charts">
    <figure v-for="(spec, i) in specs" :key="spec.title" class="gi-chart-box">
      <figcaption class="gi-chart-head">
        <span>{{ spec.title }}</span>
        <span v-if="spec.series?.length > 1" class="gi-legend">
          <span v-for="s in spec.series" :key="s.name" class="gi-legend-item">
            <i class="gi-legend-line" :class="{ 'is-dashed': s.dashed, 'is-alt': s.alt }" aria-hidden="true"></i>{{ s.name }}
          </span>
        </span>
      </figcaption>
      <div class="gi-chart" :ref="(el) => setEl(i, el)"></div>
    </figure>
  </div>
</template>

<script setup>
import { ref, watch, onMounted, onBeforeUnmount, nextTick } from 'vue'

const props = defineProps({
  // 图表清单：
  // { kind: 'bar',  title, data: [{ name, value, tip }] }                  横向条形
  // { kind: 'line', title, x: [横轴类目], series: [{ name, data: [], dashed, alt }] }   折线
  specs: { type: Array, default: () => [] },
})

const rootEl = ref(null)
// v-for 里每个容器各占一位（同一个 ref 名会被后者覆盖）
const els = []
const setEl = (i, el) => { els[i] = el }

/* —— 色板：图表吃不了 CSS 变量，按当前主题解析一次（与概览页同源）—— */
const palette = () => {
  const css = getComputedStyle(document.documentElement)
  const get = (name, fallback) => (css.getPropertyValue(name) || '').trim() || fallback
  return {
    text: get('--color-text', '#2c2825'),
    textSecondary: get('--color-text-secondary', '#6b6560'),
    tertiary: get('--color-text-tertiary', '#9c958d'),
    border: get('--color-border', '#e8e3dc'),
    elevated: get('--color-bg-elevated', '#ffffff'),
    primary: get('--color-primary', '#3a5a6b'),
    primaryHover: get('--color-primary-hover', '#2f4d5c'),
    secondary: get('--color-secondary', '#7a9270'),
  }
}

const tooltipBase = (p) => ({
  backgroundColor: p.elevated,
  borderColor: p.border,
  textStyle: { color: p.text, fontSize: 12 },
  extraCssText: 'box-shadow: 0 6px 20px rgba(44,40,37,0.12); border-radius: 6px;',
})
const axisLabel = (p) => ({ color: p.tertiary, fontSize: 11 })
const valueAxis = (p) => ({
  type: 'value',
  minInterval: 1,
  axisLine: { show: false },
  axisTick: { show: false },
  splitLine: { lineStyle: { color: p.border, type: 'dashed' } },
  axisLabel: axisLabel(p),
})

/** 分类条目多、名称长：横向条形比竖向柱好读，最大的排在最上面 */
const barOption = (spec, p) => ({
  tooltip: {
    trigger: 'axis',
    axisPointer: { type: 'shadow', shadowStyle: { color: 'rgba(148,138,126,0.10)' } },
    ...tooltipBase(p),
    formatter: (params) => {
      const d = spec.data[params.dataIndex]
      return d ? `${d.name}<br/>${d.tip}` : ''
    },
  },
  grid: { left: 4, right: 44, top: 4, bottom: 4, containLabel: true },
  xAxis: valueAxis(p),
  yAxis: {
    type: 'category',
    inverse: true,
    data: spec.data.map((d) => d.name),
    axisLine: { show: false },
    axisTick: { show: false },
    // 轴上只放短名，全名在提示框里
    axisLabel: { ...axisLabel(p), formatter: (v) => (v.length > 6 ? `${v.slice(0, 6)}…` : v) },
  },
  series: [
    {
      type: 'bar',
      data: spec.data.map((d) => d.value),
      barMaxWidth: 14,
      itemStyle: { color: p.primary, borderRadius: [0, 3, 3, 0] },
      emphasis: { itemStyle: { color: p.primaryHover } },
      label: { show: true, position: 'right', color: p.textSecondary, fontSize: 11 },
    },
  ],
})

const lineOption = (spec, p) => ({
  tooltip: {
    trigger: 'axis',
    ...tooltipBase(p),
    axisPointer: { type: 'line', lineStyle: { color: p.border, type: 'dashed' } },
  },
  grid: { left: 8, right: 14, top: 16, bottom: 4, containLabel: true },
  xAxis: {
    type: 'category',
    boundaryGap: false,
    data: spec.x,
    axisLine: { lineStyle: { color: p.border } },
    axisTick: { show: false },
    axisLabel: axisLabel(p),
  },
  yAxis: valueAxis(p),
  series: spec.series.map((s) => ({
    name: s.name,
    type: 'line',
    data: s.data,
    smooth: 0.4,
    symbol: 'circle',
    symbolSize: 5,
    lineStyle: { color: s.alt ? p.secondary : p.primary, width: 2, type: s.dashed ? 'dashed' : 'solid' },
    itemStyle: { color: s.alt ? p.secondary : p.primary, borderColor: p.elevated, borderWidth: 1.5 },
    areaStyle: s.alt
      ? undefined
      : {
          color: {
            type: 'linear',
            x: 0,
            y: 0,
            x2: 0,
            y2: 1,
            colorStops: [
              { offset: 0, color: 'rgba(58, 90, 107, 0.16)' },
              { offset: 1, color: 'rgba(58, 90, 107, 0)' },
            ],
          },
        },
  })),
})

const buildOption = (spec, p) => (spec.kind === 'line' ? lineOption(spec, p) : barOption(spec, p))

/* —— 加载与绘制 —— */
let echartsPromise = null
// 各实例共用同一份加载结果
const loadEcharts = () => {
  if (!echartsPromise) {
    echartsPromise = (async () => {
      const { use, init } = await import('echarts/core')
      const { BarChart, LineChart } = await import('echarts/charts')
      const { GridComponent, TooltipComponent } = await import('echarts/components')
      const { CanvasRenderer } = await import('echarts/renderers')
      use([BarChart, LineChart, GridComponent, TooltipComponent, CanvasRenderer])
      return init
    })()
  }
  return echartsPromise
}

const charts = new Map() // 容器 → 图表实例
let seq = 0

const render = async () => {
  const my = ++seq
  try {
    const init = await loadEcharts()
    // 等待期间快照变了、主题又切了或组件已卸载：由后一次调用负责
    if (my !== seq) return
    for (const [el, c] of charts) {
      if (!el.isConnected) {
        c.dispose()
        charts.delete(el)
      }
    }
    const p = palette()
    props.specs.forEach((spec, i) => {
      const el = els[i]
      // 容器还没长出尺寸（藏在折叠区里）时先不画，等尺寸变化事件再来
      if (!el?.clientWidth) return
      let chart = charts.get(el)
      if (chart) {
        chart.resize()
      } else {
        chart = init(el)
        charts.set(el, chart)
      }
      chart.setOption(buildOption(spec, p), true)
    })
  } catch (e) {
    // 图表加载失败不影响其余内容
    console.warn('[生成式UI] 图表渲染失败', e)
  }
}

watch(() => props.specs, () => nextTick(render), { deep: true })

let themeObserver = null
let resizeObserver = null
let resizeTimer = 0

onMounted(() => {
  nextTick(render)
  // 直接盯 data-theme：液体揭示动画期间它会来回切两次，只看 store 会停在旧色板上
  themeObserver = new MutationObserver(() => render())
  themeObserver.observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] })
  if (typeof ResizeObserver !== 'undefined') {
    resizeObserver = new ResizeObserver(() => {
      clearTimeout(resizeTimer)
      resizeTimer = setTimeout(render, 80)
    })
    resizeObserver.observe(rootEl.value)
  }
})

onBeforeUnmount(() => {
  seq++
  themeObserver?.disconnect()
  resizeObserver?.disconnect()
  clearTimeout(resizeTimer)
  charts.forEach((c) => c.dispose())
  charts.clear()
})
</script>

<style scoped>
/* 宽容器里两图并排，窄的（悬浮球面板）自动叠成一列 */
.gi-charts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 10px 16px;
}
.gi-chart-box {
  min-width: 0;
  margin: 0;
}
.gi-chart-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 11px;
  line-height: 1.6;
  color: var(--color-text-tertiary, #9c958d);
}
.gi-legend {
  display: inline-flex;
  gap: 10px;
}
.gi-legend-item {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.gi-legend-line {
  width: 12px;
  border-top: 2px solid var(--color-primary, #3a5a6b);
}
.gi-legend-line.is-dashed {
  border-top-style: dashed;
}
.gi-legend-line.is-alt {
  border-top-color: var(--color-secondary, #7a9270);
}
.gi-chart {
  width: 100%;
  height: 168px;
}
</style>
