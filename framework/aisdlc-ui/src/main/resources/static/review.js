/*
 * The review pages' script (slice 1c, section 9.1; WP36). Plain ES2017: no modules, no library. It only opens a block's
 * comment form: every form works without this file, because each block holds its own <details> element.
 *
 *   Click on a block's text      opens that block's comment form and puts the cursor in it (a click that ends a text
 *                                selection does not, so text can still be copied).
 *   A link to #b-<n>             opens the form of that block when the page loads.
 *
 * Nothing is built from text: the script only toggles the open state of elements that are in the page already.
 */
(function () {
  'use strict';

  var BLOCK_ID = /^b-\d+$/;

  function formOf(block) {
    return block ? block.querySelector('details.comment-box') : null;
  }

  function open(block) {
    var details = formOf(block);
    if (!details) {
      return;
    }
    details.open = true;
    var field = details.querySelector('textarea');
    if (field) {
      field.focus();
    }
  }

  function onClick(event) {
    var target = event.target;
    if (!target || !target.closest) {
      return;
    }
    var text = target.closest('.block-text');
    if (!text) {
      return;
    }
    var selection = window.getSelection ? window.getSelection() : null;
    if (selection && String(selection).length > 0) {
      return;
    }
    open(text.closest('li.rblock'));
  }

  function onLoad() {
    var hash = window.location.hash ? window.location.hash.substring(1) : '';
    if (BLOCK_ID.test(hash)) {
      open(document.getElementById(hash));
    }
  }

  document.addEventListener('click', onClick);
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', onLoad);
  } else {
    onLoad();
  }
}());
