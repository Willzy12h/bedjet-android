'use strict';

// The separate number lane keeps the active step legible even at zero airflow.
function drawStageBars(steps, layout) {
  if (!steps.length) return '';
  const width = 320;
  const height = 40;
  const totalMinutes = steps.reduce((sum, step) => sum + step.minutes, 0);
  const running = steps.some(step => step.active);
  let left = 0;
  let marker = '';
  const bars = steps.map((step, index) => {
    const slot = layout === 'duration' ? width * step.minutes / totalMinutes : width / steps.length;
    const gap = Math.min(1.2, slot * 0.12);
    const barHeight = step.fan ? height * step.fan / 100 : 1;
    const top = step.fan ? height - barHeight : height - 0.5;
    const radius = Math.min(4, (slot - gap) / 2, barHeight / 2);
    const opacity = step.active ? 1 : running ? 0.64 : 0.83;
    const bar = `<rect class="stepPulse" x="${left + gap / 2}" y="${top}" width="${slot - gap}" height="${barHeight}" rx="${radius}" fill="${step.colour}" opacity="${opacity}"/>`;
    if (step.active) {
      const position = 100 * (1 + left + slot / 2) / (width + 2);
      marker = `<i class="stageNumber" style="left:${position}%">${index + 1}</i>`;
    }
    left += slot;
    return bar;
  }).join('');
  const plot = `<svg viewBox="-1 -3 322 46" preserveAspectRatio="none" aria-hidden="true">${bars}</svg>`;
  return running ? `<span class="plotWithLane">${plot}<span class="stageLane" aria-hidden="true">${marker}</span></span>` : plot;
}
