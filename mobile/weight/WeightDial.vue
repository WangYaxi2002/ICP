<template>
  <svg class="wm-dial" viewBox="0 0 126 100" aria-hidden="true">
    <path
      d="M7 88 A54 54 0 0 1 115 88"
      fill="none"
      stroke="#b8e6d6"
      stroke-opacity=".2"
      stroke-width="1"
    />
    <path
      d="M17 88 A44 44 0 0 1 105 88"
      fill="none"
      stroke="#b8e6d6"
      stroke-opacity=".34"
      stroke-width="1.5"
    />
    <g v-for="n in 21" :key="n" :transform="'rotate(' + ((n - 1) * 9 - 90) + ' 61 88)'">
      <path
        :d="n % 5 === 1 ? 'M61 32 v9' : 'M61 33 v4'"
        fill="none"
        stroke="#beeadb"
        :stroke-opacity="n % 5 === 1 ? 0.85 : 0.48"
        :stroke-width="n % 5 === 1 ? 2 : 1"
      />
    </g>
    <path d="M57.5 86 L88 57 L64.5 90 Z" fill="#bbefce" />
    <circle cx="61" cy="88" r="5" fill="#b8e7ce" />
    <circle cx="61" cy="88" r="2" fill="#397c69" />
  </svg>
</template>
