# Validação do editor em grid — 26/10/2026

Implementação concluída: cards neutros, amostras sob o item, painel/modal de edição,
travas explícitas e filtros por tipo. Os componentes novos e ajustes ficaram na
R-UI Lib **0.7.0**, consumida como dependência separada.

Revalidado no mesmo dia após as [harmonias no círculo HSL, variação e prioridade](harmony-plan.md).
Os números abaixo são dessa segunda rodada.

## Resultado

| Verificação | Resultado |
|---|---|
| Build normal limpo e pacote | Aprovado, sem fixtures |
| Testes de domínio, amostragem e persistência | **61**, sem falhas |
| R-UI Lib Forge 1.20.1 / Java 17 | **219 verificações / 35 capturas** |
| R-UI Lib NeoForge 1.21.1 / Java 21 | **219 verificações / 35 capturas** |
| Regressão completa vanilla | **109 verificações** (inclui o *Take all* no Criativo, conferido no cliente e no servidor integrado) |
| Regressão com Create, Chipped e Rechiseled | **44 verificações** |
| Aceitação do grid vanilla | **67 verificações** |
| Aceitação do grid com Create, Chipped e Rechiseled | **75 verificações** |

`verifyArtifacts` confirmou Java 17/21, 108 classes por loader e 75 fontes
compartilhadas idênticas. Os testes reais usaram Windows 11, i5-12600K,
16 GB RAM e Radeon RX 5700 XT. O corpus usa Create 6.0.10, Chipped 4.0.2,
Rechiseled 1.2.6 e suas dependências locais; terceiros não são distribuídos.

## Cenários confirmados

- Cards com 2, 5 e 8 posições, até quatro colunas, largura mínima e rolagem vertical.
- Seleção sem alterar o rascunho, controles filhos independentes e foco de teclado
  preservado ao recompor o painel.
- Estados livre, bloco e cor; bloqueio indisponível no vazio; geração individual
  desabilitada para bloco travado; alvo livre exibido mesmo fora do perfil.
- Aplicar/cancelar cor, inclusive em posição vazia, e retorno ao editor estreito.
- Redimensionar para largura grande troca o modal pelo painel lateral.
- Filtros transacionais, atalhos aditivos, nenhum tipo permitido, contagens,
  referências retidas fora do filtro e novos candidatos respeitando a restrição.
- Referências pela mão e alvo rejeitam escadas com filtro de blocos inteiros.
- Rascunhos antigos sem tipos preservam referências e migram para todos; escolhas
  vazias persistem. Índices antigos são reconstruídos por versão/fingerprint.
- Tipos vanilla, subclasses de mods e fallback com diagnóstico. Grama alta e kelp
  ficam em outros; lama e areia das almas continuam em blocos inteiros.
- Alternativas antigas não populam outra posição após troca de seleção.
- Reload, cache válido/corrompido, conteúdo/ordem de packs, respostas antigas e
  interrupção de extração por reload continuam cobertos pela regressão.

## Harmonias, variação e prioridade

- As oito harmonias, com 80 pedidos cada, ficaram abaixo de 50 ms no vanilla. O p95
  mais lento foi Similar, com **4,05 ms**. As demais ficaram abaixo de 1,2 ms.
- As seis combinações de prioridade × variação preencheram oito posições distintas em
  todos os 80 pedidos (Tetrádica). O p95 mais lento foi *Contains/Strict*, com **2,89 ms**.
- A linha de opções mostra os três selects. Cada card livre exibe a cor-alvo, e o card
  com cor travada mostra só a trava.
- *Strict* com uma cor travada repete exatamente a paleta ao gerar de novo. Clicar no
  alvo trava aquela cor, e editar o rascunho apaga os alvos antigos.
- Variação e prioridade persistem no rascunho.
- Capturas: [vanilla](../runs/client/grid-validation/harmony-targets.png) e
  [com mods](../runs/corpus/grid-validation/harmony-targets.png), com Complementar,
  *Strict* e *Predominant* a partir de `#B03A2E`. São três posições no polo vermelho
  e duas no ciano.
- No vanilla, a base de validação inclui fixtures de cor chapada, e uma delas
  (`fixture_tinted`) pode aparecer como candidata. Elas não são distribuídas.

No corpus (12.320 IDs, 7.427 elegíveis), todas as combinações também ficaram abaixo
de 50 ms e preencheram oito posições:

| Medição (p95, 80 pedidos) | Vanilla | Corpus |
|---|---:|---:|
| Similar | 4,05 ms | **42,19 ms** |
| Demais harmonias | 0,56–1,17 ms | 11,89–18,70 ms |
| Prioridade × variação (8 posições) | 0,69–2,89 ms | 15,76–32,91 ms |
| Busca semelhante | 0,41 ms | 5,78 ms |

Similar é o caso mais caro, pois compara perfis inteiros contra todos os candidatos
em cada posição. No corpus sobram cerca de 8 ms até a meta. O registro anterior, com
quatro harmonias, tinha 29,36 ms como pior p95. É uma única execução neste hardware,
sem repetição para medir variância.

## Catálogo e limites

| Conjunto | Catalogados | Visualmente elegíveis | Inteiros elegíveis |
|---|---:|---:|---:|
| Vanilla + fixtures | 1069 | 636 | 379 |
| Create + Chipped + Rechiseled + fixtures | 12320 | 7427 | 6143 |

Tipos são metadados estruturais; não substituem a elegibilidade visual do motor.
Uma categoria pode mostrar zero candidatos. Formas customizadas que não seguem
classes vanilla podem cair em inteiros/outros. A caixa cúbica precisa ter algum
volume de colisão para não confundir plantas com blocos de construção. A análise
usa o estado padrão, sem depender do mundo ativo.

A primeira abertura reconstrói o índice para adicionar tipos. O corpus levou
45,38 s na execução fria registrada (a revalidação usou o cache quente, pois as
harmonias não mudam a extração); filtros usam o catálogo pronto e não
reextraem texturas. O orçamento de extração continua sendo flexível: modelos
individuais complexos podem causar pausas na primeira indexação.

## Evidências e pacote

- [Resultados compactos e verificações](grid-validation-results.json).
- [Grid com cinco posições](../runs/client/grid-validation/grid-five.png).
- [Filtro de tipos](../runs/client/grid-validation/grid-filters.png).
- [Editor estreito](../runs/client/grid-validation/grid-narrow-editor.png).
- [Oito posições com mods](../runs/corpus/grid-validation/grid-eight-wide.png).
- [Alvos da harmonia](../runs/client/grid-validation/harmony-targets.png).
- Relatórios completos: `runs/client/dbp-validation/`,
  `runs/{client,corpus}/grid-validation/` e
  `../r-ui-lib/{forge,neoforge}/runs/client/ui-validation/`.

O ZIP contém dois JARs separados e licenças. Não inclui classes/recursos das fixtures
nem incorpora a biblioteca no JAR do mod. Substitua a R-UI Lib anterior pela versão
0.7.0 incluída no pacote. Nenhum commit, tag, push ou publicação foi realizado.

SHA-256 do ZIP: `9ff204407fd15b803856bc6f55f091fb9221f000ac42f0386bf6b5178fce9ea5`.
