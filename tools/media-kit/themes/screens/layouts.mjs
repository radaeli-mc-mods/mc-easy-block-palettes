// "screens": a header over full-size in-game screenshots, which the built-in layouts shrink to icons.
export default {
  screens: async (section, id, { esc, rich, data }) => {
    if (!Array.isArray(section.entries) || !section.entries.length)
      throw Error(`${id}.entries must be nonempty`);
    const figures = await Promise.all(
      section.entries.map(
        async (entry) =>
          `<figure><img src="${await data(entry.image)}" alt="${esc(entry.alt)}">${entry.description ? `<figcaption>${rich(entry.description)}</figcaption>` : ""}</figure>`,
      ),
    );
    return `<section class="card screens" style="--columns:${Number(section.columns ?? 1)}"><header><h1>${rich(section.title)}</h1><p>${rich(section.description)}</p></header><div class="shots">${figures.join("")}</div></section>`;
  },
};
