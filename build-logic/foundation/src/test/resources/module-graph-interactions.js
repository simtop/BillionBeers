// The fixture is a -> b -> c -> a. Only a -> b also has test scope.
(() => {
  const cy = window.testGraph;
  const byId = id => document.getElementById(id);
  const search = byId('module-search');
  const details = byId('details');
  const check = (condition, message) => {
    if (!condition) throw new Error(message);
  };

  function selected(path) {
    const hash = new URLSearchParams(location.hash.slice(1));
    check(hash.get('module') === path, 'Wrong module in URL for ' + path);
    check(search.value === path && details.querySelector('strong').innerText === path,
      'Search and details must show ' + path);
    check(cy.nodes('.selected-node:visible').id() === path, 'Expected visible selection ' + path);
  }

  let result = 'passed';
  try {
    selected(':a');
    check(!byId('cycle-warning').hidden, 'Expected a cycle warning');
    check(byId('focus').checked && cy.edges(':visible').length === 2, 'Expected focused deep link');
    byId('transitive').click();
    check(cy.edges(':visible').length === 3, 'Transitive traversal must include b -> c');
    byId('transitive').click();
    check(cy.edges(':visible').length === 2, 'Disabling traversal must restore direct edges');
    byId('focus').click();
    check(cy.edges(':visible').length === 3, 'Removing focus must restore all edges');

    details.querySelector('[data-module=":b"]').click();
    selected(':b');
    check(!location.hash.includes('focus='), 'Unfocused link must drop focus');
    document.querySelector('#scope-filters input[value="main"]').click();
    selected(':b');
    check(cy.edges(':visible').empty() && !details.querySelector('[data-module]'),
      'Disabling all scopes must hide edges and links');
    document.querySelector('#scope-filters input[value="test"]').click();
    check(cy.edges(':visible').length === 1 && details.querySelector('[data-module=":a"]'),
      'Test scope must restore the incoming edge from a');

    search.value = 'C';
    search.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }));
    selected(':c');
    search.value = ':a';
    byId('select-module').click();
    selected(':a');

    cy.zoom(cy.minZoom());
    byId('fit-graph').click();
    check(cy.zoom() > cy.minZoom(), 'Fit must zoom in on the fixture');
    let layoutStarted = false;
    cy.one('layoutstart', () => { layoutStarted = true; });
    byId('reset-graph').click();
    check(layoutStarted, 'Reset must run the layout');
    byId('clear-selection').click();
    check(!location.hash && !search.value && !details.querySelector('strong') &&
      cy.nodes('.selected-node').empty(), 'Clear must remove the selection and URL fragment');
  } catch (error) {
    result = String(error);
  }
  fetch('/result', { method: 'POST', body: result });
})();
