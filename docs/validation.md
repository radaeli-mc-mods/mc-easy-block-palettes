# Validação do MVP — 26/10/2026

> Este registro preserva a validação inicial do MVP. Os resultados atuais do editor em grid e dos filtros por tipo estão em [grid-validation.md](grid-validation.md).

As seis fases do plano foram implementadas. A interface usa exclusivamente
componentes da R-UI Lib; previews, swatches, seletor de cor, rolagem horizontal,
fundos locais e correções de componentes existentes estão na própria biblioteca.

Ambiente: Windows 11, Java 21, NeoForge 21.1.236 / Minecraft 1.21.1,
Intel i5-12600K, 16 GB RAM e Radeon RX 5700 XT. Os resultados são deste ambiente,
sem extrapolação para outros computadores ou qualquer modpack.

## Evidências

- Build limpo e **24 testes** do domínio, amostragem e persistência:
  `gradlew clean packageMvp`, todos aprovados.
- Biblioteca: builds Forge 1.20.1 / Java 17 e NeoForge 1.21.1 / Java 21;
  `verifyArtifacts` confirmou metadados, bytecode e fontes compartilhadas.
- Biblioteca no cliente real: **210 verificações e 35 capturas em cada loader**.
- Mod no cliente real: geração, modos de trava, aplicação/cancelamento de cor,
  regeneração individual, oito posições, modal de busca em janela estreita,
  referência pela mão e pelo bloco observado, e abertura da Creative.
- Fixtures separadas da distribuição: modelo de item diferente do bloco, UV
  parcial, tint, textura ausente, animação, alpha parcial, overrides contextuais
  e modelo deliberadamente instável. A última é excluída como `UNSTABLE_MODEL`.
- Reload: snapshot invalidado, cache válido reutilizado, cache corrompido
  reconstruído, mesma pasta de pack com bytes alterados, precedência e reordenação
  de packs, consulta antiga descartada e reconstrução interrompida por novo reload.
- Servidor dedicado de desenvolvimento chegou a `Done` sem executar o construtor
  cliente do Dynamic Block Pallets nem gerar erro de carregamento de classes cliente.

O [registro compacto em JSON](validation-results.json) preserva as verificações e
métricas. Relatórios completos e capturas ficam nos diretórios de execução:

- `runs/client/dbp-validation/`
- `runs/small-corpus/dbp-validation/`
- `runs/corpus/dbp-validation/`
- `../r-ui-lib/{forge,neoforge}/runs/client/ui-validation/`

## Cobertura e desempenho

| Conjunto | IDs catalogados | Elegíveis | P95 mais lento de geração | P95 busca semelhante |
|---|---:|---:|---:|---:|
| Vanilla + fixtures | 1.069 | 636 | 2,91 ms | 0,58 ms |
| Rechiseled + dependências + fixtures | 4.696 | 813 | 8,53 ms | 0,72 ms |
| Create + Chipped + Rechiseled + dependências + fixtures | 12.320 | 7.427 | 29,36 ms | 4,23 ms |

Foram medidas as quatro harmonias, com 80 pedidos por harmonia e 80 buscas
semelhantes. Todos os conjuntos incluem nove fixtures de desenvolvimento. Nenhuma fixture é distribuída no JAR normal.

Versões do corpus: Create 6.0.10, Chipped 4.0.2, Rechiseled 1.2.6, Athena 4.0.6,
Fusion 1.3.16 e as dependências declaradas pelos respectivos JARs locais. Não há
adaptações específicas por mod no extrator.

Indexação fria medida: aproximadamente **7,27 s** no conjunto menor e **49,89 s**
no corpus de referência, após os recursos estarem prontos. Houve 109.007 acessos
reutilizados a sprites no corpus. Em reload vanilla com cache válido, fingerprint
e leitura ficaram em aproximadamente 0,17 s, sem coleta de quads ou pixels.

Durante a indexação do corpus, os intervalos de frame tiveram p95 de **21,84 ms**
e máximo de **48,66 ms**; no conjunto menor, 21,52 ms / 27,57 ms. São intervalos
observados em uma janela de até 512 frames no cliente de teste, não tempos isolados de GPU. O orçamento de 3 ms é
por lote e não interrompe um modelo individual: a maior extração de tick medida
no corpus chegou a 63,54 ms. Portanto, ainda podem ocorrer pequenas pausas na
primeira análise de modelos complexos. O cache evita repetir essa análise.

## Revisão visual e limites

As capturas foram inspecionadas junto às interações reais. Os perfis de modelos
convencionais dos três mods apresentaram cores coerentes com seus itens. A revisão
identificou itens aparecendo por cima de modais; a ordem de desenho foi corrigida
diretamente em `R-UI Lib/Modal` e recebeu captura de regressão nos dois fluxos.

O gate é conservador: modelos especiais, contextualização por overrides,
animações, transparência parcial, tint não resolvido e recursos ausentes ficam no
catálogo com motivo, mas não entram nas sugestões. A estabilidade observada em
duas seeds e dois ticks não demonstra que qualquer código de terceiros permanecerá
imutável para sempre; essa limitação está documentada no guia técnico.

O pacote contém dois JARs separados, mod e biblioteca, além das licenças. O build
normal deve ser usado após as execuções com `-Pvalidation`; `packageMvp` recusa
empacotar com essa opção. Nenhum commit, tag ou publicação foi realizado.
