// ECharts 按需注册：只打包实际用到的图表 / 组件 / 渲染器。
// ★ 用 `echarts/core` 而不是 `echarts`，否则全量图表库会把首屏分包撑到 1MB 级。
import * as echarts from 'echarts/core'
import { BarChart, LineChart } from 'echarts/charts'
import { GridComponent, TitleComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

echarts.use([
  BarChart,
  LineChart,
  GridComponent,
  TitleComponent,
  TooltipComponent,
  CanvasRenderer
])

export default echarts
