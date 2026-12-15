/**
 * 确定性伪随机（各场景共用）
 *
 * 三维场景里的分布（纸页位置、书脊高度、空位落点）都靠它生成。
 * 固定种子让每次刷新画面一致——调参时如果每次都不一样，就没法判断改动有没有效果。
 */
const LCG = { multiplier: 16807, modulus: 2147483647 }

export function createRandom(seed) {
  let state = seed
  return () => {
    state = (state * LCG.multiplier) % LCG.modulus
    return state / LCG.modulus
  }
}
