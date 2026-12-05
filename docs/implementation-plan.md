# Dynamic Block Pallets — plano de implementação do MVP

> Atualização aprovada: a apresentação em colunas e a regra de conflito com filtros foram substituídas pelo [editor em grid](grid-editor.md). As demais decisões de escopo do MVP permanecem.
>
> Atualização de 26/10/2026: as quatro harmonias em OKLCH deram lugar a oito harmonias no círculo HSL, com variação Estrita/Livre e prioridade de bloco. Ver [harmony-plan.md](harmony-plan.md).

## 1. Objetivo e decisões consolidadas

Entregar um mod exclusivamente cliente para **descobrir combinações de blocos, gerar paletas e refiná-las em um editor básico**, usando Minecraft 1.21.1, NeoForge 21.1.236 e Java 21.

O PRD fornecido define o motor. As decisões desta conversa acrescentam o editor e sua experiência de uso.

- Implementar do zero sobre o scaffold de `dynamic-block-pallets`, sem reutilizar código do Easy Block Pallets.
- Preservar o ID `dynamic_block_pallets` e o pacote-base `com.radaeli.dynamicblockpallets`.
- Usar **R-UI Lib em toda a interface**.
- Incluir análise visual, índice persistente, quatro harmonias, travas, filtros, diagnóstico e retomada automática do rascunho.
- Deixar coleção de paletas, reordenação, desfazer/refazer, compartilhamento e integrações JEI/EMI para versões posteriores. A obtenção de itens no Criativo saiu depois do MVP como o botão **Take all**, que põe a paleta na hotbar.

## 2. Experiência do editor e responsabilidade da R-UI Lib

### Fluxo e controles

Um atalho configurável, inicialmente **K**, abre o editor e retoma o rascunho da instância. Na primeira abertura, apresentar cinco posições vazias e opções para começar por busca, bloco na mão, bloco observado ou paleta aleatória.

- Usar colunas coloridas com preview ampliado do item, nome, amostras extraídas e controles da posição.
- Disponibilizar busca por nome/ID, alternativas e filtros em painel lateral.
- Permitir de **2 a 8 posições**, com cinco como padrão e harmonia **análoga** inicialmente selecionada.
- Oferecer Similar, Monocromática, Análoga e Complementar.
- Referências escolhidas manualmente entram travadas por bloco. Escolher uma referência deixa as demais posições aguardando o comando de geração.
- “Paleta aleatória” gera imediatamente uma composição sem travas iniciais.
- Gerar globalmente ou regenerar somente a posição selecionada. Alterar esquema, filtros, blocos ou cores não dispara geração automática.
- Na regeneração individual, preservar todas as outras posições e seus modos de trava.
- Ao reduzir o tamanho, remover posições finais somente quando destravadas; posições travadas exigem desbloqueio prévio.

As travas terão três modos:

| Modo | Comportamento |
|---|---|
| `NONE` | Permite substituir o bloco na próxima geração. |
| `BLOCK` | Preserva exatamente o bloco e sua posição. |
| `COLOR` | Preserva exatamente a cor-alvo e a posição, permitindo substituir o bloco. |

A trava de cor aceita uma amostra extraída ou uma cor livre, escolhida por seletor e hexadecimal `#RRGGBB`. Aplicar confirma a escolha; cancelar preserva o valor anterior.

Os filtros permitem selecionar namespaces e ignorar IDs específicos. Conflitos com blocos travados impedem a geração e recebem explicação visível.

### Regra obrigatória da biblioteca

**Todo componente genérico novo e toda alteração necessária em um componente existente serão implementados diretamente na R-UI Lib.** O mod apenas compõe os componentes e conecta eventos às regras de paleta.

Preparar na biblioteca:

- Preview de item com tamanho configurável e tooltip.
- Amostras de cor selecionáveis.
- Seletor de cor com controles visuais, hexadecimal, preview, aplicar e cancelar.
- Fundos configuráveis nos containers utilizados pelas colunas.
- Rolagem horizontal para manter as posições acessíveis em espaços estreitos.

Preservar os comportamentos padrão dos componentes existentes. Atualizar documentação, categorias e layouts correspondentes do playground, conforme o `AGENTS.md` da biblioteca, e validar os componentes compartilhados em Forge e NeoForge.

Consumir a biblioteca como **JAR separado e dependência obrigatória no cliente**, com versão mínima correspondente às APIs utilizadas e dependência reproduzível no desenvolvimento e CI.

A tela terá tema escuro local, cantos retos e superfícies legíveis para controles. O fundo representa a cor dominante do bloco ou a cor-alvo em `COLOR`. Em janelas estreitas, o painel lateral abre como modal.

## 3. Arquitetura e contratos

### Extração e domínio

Separar domínio puro, adaptador Minecraft, persistência e apresentação. O domínio deve ser testável sem iniciar Minecraft; modelos, sprites e objetos de renderização ficam no adaptador cliente.

- Enumerar todos os IDs de `BuiltInRegistries.BLOCK`, mantendo catálogo completo com elegibilidade e motivo de exclusão.
- Analisar o `ItemStack` padrão e seu modelo efetivo em contexto GUI, incluindo overrides, transformações e passes pertinentes ao renderer. Seguir as [APIs de modelos da versão 1.21.1](https://docs.neoforged.net/docs/1.21.1/resources/client/models/bakedmodel/).
- Coletar quads sem duplicação, respeitando UVs, área geométrica e tint do item. Não substituir o perfil por `MapColor`, `particleIcon` ou aparência de um estado colocado no mundo.
- Amostrar deterministicamente as regiões utilizadas, com limite inicial de 32×32 amostras por região.
- Quantizar em até cinco cores ponderadas usando K-Means determinístico em OKLab; usar OKLCH para harmonias.
- No MVP, aceitar transparência binária, ignorando pixels transparentes. Excluir transparência parcial, animações, renderizadores especiais, recursos ausentes e resolução visual ou tint não comprovadamente estáveis.
- Falhas individuais excluem o candidato com diagnóstico, sem interromper o catálogo inteiro.

### Índice, cache e concorrência

- Publicar snapshots imutáveis contendo catálogo completo, perfis elegíveis, geração e fingerprint.
- Manter acessos Minecraft na thread apropriada, em lotes limitados; executar quantização, ranking e persistência em executor dedicado.
- Invalidar consultas quando começar um reload e descartar tarefas e respostas de gerações anteriores.
- Persistir manifesto, índice e resultados reutilizáveis de sprites em JSON versionado com GZIP, checksum e substituição atômica.
- Incluir no fingerprint versões, mods, IDs registrados, ordem e conteúdo dos recursos e parâmetros dos algoritmos. No MVP, invalidar integralmente quando houver incompatibilidade.
- Em cache válido, restaurar o índice sem coleta de quads ou extração de pixels. Cache corrompido provoca reconstrução.

### Serviços públicos

Expor status/progresso, consulta de perfil ou exclusão, busca semelhante e por cor, geração, regeneração global ou por posição, diagnóstico e reconstrução assíncrona.

Os contratos transportam IDs e valores de domínio, sem objetos ativos de renderização. Toda resposta identifica a geração do índice; a apresentação descarta respostas ultrapassadas.

A geração:

- Usa somente candidatos elegíveis e respeita todos os filtros.
- Considera o perfil multicolorido e suas proporções, evitando justificar combinações por detalhes mínimos.
- Preserva travas e evita IDs duplicados.
- Produz resultados idênticos para índice, pedido e seed idênticos.
- Sem âncoras, escolhe uma referência elegível pela seed.
- Retorna resultado parcial ou ausência de candidatos sem flexibilizar travas ou confiança.

Persistir o rascunho separadamente do cache: posições, IDs, cores travadas, esquema e filtros. Preservar referências que se tornem ausentes ou inelegíveis, sinalizando a necessidade de correção antes de gerar.

## 4. Fases e critérios de passagem

| Fase | Entrega | Critério de passagem |
|---|---|---|
| **0 — Fundação e diagnóstico** | Isolamento cliente, testes do domínio e diagnóstico novo de modelo efetivo, pixels, tint e reload. | Provar extração convencional e exclusões; confirmar início do reload e momento seguro após baking. |
| **1 — R-UI Lib** | Componentes novos, ajustes existentes, documentação e exemplos do playground. | Demonstrar interação, teclado, tooltips, modais e rolagem nos dois loaders antes de integrar o editor. |
| **2 — Catálogo e perfis** | Descoberta integral, extração, quantização e gate de confiança. | Todos os IDs com status final; perfis coerentes no corpus; inelegíveis fora das sugestões. |
| **3 — Cache e lifecycle** | Snapshots, fingerprint, cold/warm start, cancelamento e persistência. | Cache válido evita reanálise; reload e corrupção reconstruem sem expor dados incompatíveis. |
| **4 — Matching e geração** | Harmonias, filtros, seeds, travas e regeneração global/individual. | Resultados reproduzíveis, sem duplicatas e com preservação rigorosa das posições protegidas. |
| **5 — Editor e validação integrada** | Tela completa do MVP, rascunho e mensagens de estado. | Fluxo utilizável no cliente real, incluindo mudanças de recursos, candidatos insuficientes e retomada do jogo. |

Expor comandos cliente sob `/dbp` para status, inspeção de bloco, reconstrução e exportação de diagnóstico. Registrar cobertura, exclusões, reutilização de sprites, tempos por fase, memória aproximada e latência das consultas.

## 5. Testes e definição de pronto

- **Domínio:** conversões de cor, quantização, pesos, cores neutras, harmonias, determinismo, filtros, duplicatas, múltiplas travas e resultados parciais.
- **Extração real:** concreto, terracota, troncos, tábuas, tijolos, grama/folhas, vidro e redstone lamp; modelos convencionais de pelo menos três mods, priorizando Create, Chipped e Rechiseled.
- **Fixtures novas:** UV parcial, tint, missing texture, modelo de item diferente do bloco, instabilidade, animação e transparência parcial.
- **Lifecycle/cache:** reinício válido, recursos alterados mantendo o mesmo nome do pack, ordem dos packs, corrupção e reload durante construção ou consulta.
- **Interface:** referências por busca/mão/alvo, seletor de cor, travas, filtros conflitantes, geração individual, redimensionamento e rascunho após reinício.
- **Compatibilidade:** entrada do mod restrita ao cliente; instalação acidental no servidor dedicado não carrega classes cliente.
- **Performance:** medir vanilla, conjunto decorativo pequeno e modpack de referência; meta inicial de p95 abaixo de 50 ms para matching/geração após `READY`, com frame-time acompanhado durante indexação.

O MVP só estará concluído após build e testes automatizados, comparação visual direta com itens na Creative e uso real do editor. Compilação e capturas isoladas não substituem esses aceites.
