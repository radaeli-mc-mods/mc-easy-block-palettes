# Dynamic Block Pallets — evolução das harmonias, variação e prioridade

> Referência teórica: [htmlcolorcodes.com/color-wheel](https://htmlcolorcodes.com/color-wheel/). Decisões aprovadas em 2026-10-26.

## 1. Diagnóstico do motor atual

- **Perfil do bloco:** K-means ponderado em OKLab gera até 5 amostras por textura; o peso é a fração de área. A “dominante” é a amostra de maior peso.
- **Âncora:** cor travada, dominante de bloco travado ou, sem travas, dominante de um candidato sorteado.
- **Alvos:** `Colors.harmony` girava o matiz em OKLCH conforme o índice do slot (Complementar alternava slots ímpares). O número de slots (2–8) não conversava com o número de cores da harmonia.
- **Priorização:** `Σ peso × distância(alvo, amostra) + 0.12 × (1 − massa próxima)`. É uma média da textura inteira: favorece blocos uniformes e penaliza blocos que apenas contêm a cor.
- **Escolha:** sorteio entre até 6 candidatos a menos de 0.018 do melhor.
- **Várias travas:** cada slot faz a média dos alvos de todas as âncoras, que podem se contradizer.

## 2. Decisões

| Tema | Decisão |
|---|---|
| Círculo cromático | Polos gerados em **HSL** (fiel ao site: gira o matiz, preserva saturação e luminosidade); comparação de blocos continua em **OKLab**. |
| Harmonias | Similar e Monocromática (próprias do mod) + Análoga, Complementar, Split complementar, Triádica, Tetrádica (retângulo, 60°) e Quadrada (90°). |
| Distribuição | Polo da base recebe peso 2, os demais peso 1 (ideia 60-30-10). Slots excedentes viram shades/tints do próprio polo. |
| Variação | `STRICT` sem aleatoriedade (mesma entrada → mesma paleta); `FREE` com desvio sorteado de luminosidade, chroma e matiz. Internamente uma amplitude 0–1. |
| Prioridade | `BALANCED` (fórmula atual, padrão), `PREDOMINANT` e `CONTAINS`. |
| Rascunhos antigos | Campos novos ausentes assumem o padrão, como em `Filters.allowedTypes`. |

### Polos por harmonia

A ordem abaixo é a de prioridade: com menos slots que polos, entram os primeiros.

| Harmonia | Polos (graus) |
|---|---|
| Similar / Monocromática | 0 |
| Análoga | 0, −30, +30 |
| Complementar | 0, 180 |
| Split complementar | 0, 150, 210 |
| Triádica | 0, 120, 240 |
| Tetrádica | 0, 180, 60, 240 |
| Quadrada | 0, 180, 90, 270 |

Na paleta, os grupos aparecem pela posição no círculo (−180° a 180°), e cada grupo vai do mais escuro ao mais claro.

## 3. Fases

### Fase 1 — harmonias corretas (domain) ✅
- `Harmony` passa a declarar seus polos.
- `Harmonies` (novo) planeja os alvos de todos os slots: distribui slots entre polos por maior resto, gira o matiz em HSL e cria a escada de luminosidade (OKLab L) dentro de cada grupo.
- Âncoras neutras (chroma OKLab < 0.025) ignoram polos e viram uma escada única de luminosidade.
- `PaletteEngine` usa o plano por âncora; a UI ganha os rótulos novos.
- Testes: rotações exatas (vermelho → ciano, verde, azul, `#80FF00`), contagem por polo, neutros, escada monotônica e alvos distintos.

### Fase 2 — variação Estrita × Livre ✅
- Campo `Variation` no `Draft` (padrão e migração de rascunhos antigos: `FREE`).
- Sem travas, a âncora continua sorteada também no modo estrito; com uma trava, a paleta não depende do seed.
- `STRICT`: alvos exatos e escolha do melhor candidato.
- `FREE`: por alvo, ΔL ±0.12, chroma ×0.5–1.1 e matiz ±10°, sorteados pelo seed; mantém o sorteio entre os melhores.

### Fase 3 — prioridade de bloco ✅
- Campo `Priority` no `Draft` (padrão e migração de rascunhos antigos: `BALANCED`). Também vale para a busca de alternativas por cor travada.
- A harmonia Similar compara perfis inteiros e não usa a prioridade.
- `PREDOMINANT`: distância até a dominante, penalizada quando ela cobre pouca área.
- `CONTAINS`: menor distância entre o alvo e qualquer amostra com pelo menos ~12% da área.
- `BALANCED`: fórmula atual.
- Em `CONTAINS`, a âncora de um bloco travado pode partir de qualquer amostra relevante.

### Fase 4 — âncoras e interface ✅
- A primeira trava define a base; as demais reivindicam o alvo planejado mais próximo (OKLab), sem média entre âncoras. Os slots livres recebem os alvos restantes na ordem do círculo.
- Similar compara com todos os blocos de referência; sem blocos de referência, mira a cor.
- Selects de Harmonia, Variação e Prioridade numa linha com rolagem horizontal.
- `Result.targets` informa a cor que cada slot mirou. Como os cards ficam em grade, o alvo aparece como uma amostra em cada card livre (clique trava a cor), em vez de uma barra única; some ao editar o rascunho.

### Fase 5 — validação e documentação ✅
- `ClientValidation` mede as oito harmonias e as seis combinações de prioridade × variação. `GridValidation` cobre selects, alvos nos cards, repetição em *Strict*, trava pelo alvo e persistência.
- Regressão vanilla (107) e com Create/Chipped/Rechiseled (44), grid vanilla (67) e grid com os mesmos mods (75) aprovados. O pior p95 de geração no corpus é Similar, com 42,19 ms (meta: 50 ms). São 61 testes unitários. Ver [grid-validation.md](grid-validation.md).
- `grid-editor.md` e `implementation-plan.md` revisados.
