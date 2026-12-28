/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { ReportSpec } from '@studio/common/lib/types';
import type { DesignerDocument } from './designerApi';
import type { QuickMode } from './quickMode';

/** A hand edit that was put back, stayed over Quick's change, or has no place any more (CWBA-384). */
export interface QuickEdit {
  code: string;
  property?: string;
  kind?: string | null;
  name?: string | null;
  text: string;
}

/** What one undo step holds: the ids in `document` belong to `settings` and `rebuilt`, so the three always go together. */
export interface QuickState {
  document: DesignerDocument;
  settings: ReportSpec;
  rebuilt?: boolean;
}

export interface QuickAnswer extends QuickState {
  /** Only for the first Quick change: the state that was sent, with the ids to use from now on. */
  before?: QuickState;
  quick: QuickMode;
  kept: QuickEdit[];
  both: QuickEdit[];
  lost: QuickEdit[];
}

/** How long without another change before one goes to the server: it takes a second or so there. */
export const CHANGE_PAUSE_MS = 500;

/**
 * Quick's changes to a .prpt (CWBA-383), sent to the server one after another. The author keeps typing meanwhile:
 * `wanted` is what the controls show, `state` the last report the server made. An answer that a newer change has
 * overtaken is dropped, and the newer change, which holds the older one too, is sent on the same state.
 */
export class QuickChanges {
  wanted: ReportSpec;
  private timer: ReturnType<typeof setTimeout> | undefined;
  private running = false;
  /** Counts changes and resets: an answer counts only if this is still what it was when it was asked for. */
  private turn = 0;
  private waiting = false;
  private held = false;
  /** Did the newest change get into the report? */
  private accepted = true;
  private idle: ((ok: boolean) => void)[] = [];

  constructor(public state: QuickState, private readonly on: {
    apply: (state: QuickState, change: ReportSpec) => Promise<QuickAnswer>;
    /** Hand edits would be lost: does the author go on? */
    confirm: (lost: QuickEdit[]) => Promise<boolean>;
    /** Takes the answer into the report; returns the state to go on from. */
    applied: (answer: QuickAnswer) => QuickState;
    refused: (reason: Error) => void;
    /** `wanted`, `state` or `busy` changed. */
    changed: () => void;
  }, private readonly pause = CHANGE_PAUSE_MS) {
    this.wanted = state.settings;
  }

  /** The report on the screen is behind the controls. */
  get busy() {
    return this.waiting || this.running;
  }

  change(settings: ReportSpec) {
    this.turn++;
    this.wanted = settings;
    this.waiting = true;
    this.accepted = true;
    clearTimeout(this.timer);
    this.timer = setTimeout(() => void this.send(), this.pause);
    this.on.changed();
  }

  /** Undo, redo, an edit in Designer or a save: changes not applied yet are dropped, and an answer on its way too. */
  reset(state: QuickState) {
    this.turn++;
    clearTimeout(this.timer);
    this.waiting = false;
    this.accepted = false;
    this.state = state;
    this.wanted = state.settings;
    this.settle();
  }

  /** During a save nothing is sent: the file gets a new version. Changes made meanwhile wait for {@link release}. */
  hold() {
    this.held = true;
  }

  get saving() {
    return this.held;
  }

  /** The save has ended: goes on from the saved state. */
  release(state: QuickState) {
    if (!this.held) return;
    this.held = false;
    this.state = state;
    if (!this.waiting) this.wanted = state.settings;
    this.settle();
  }

  /**
   * Sends a waiting change now and resolves when nothing is on its way: before a save or a change of mode. False when
   * the change didn't get into the report: it was refused, or the author didn't want what it would lose.
   */
  flush(): Promise<boolean> {
    if (!this.busy) return Promise.resolve(true);
    const done = new Promise<boolean>((r) => this.idle.push(r));
    clearTimeout(this.timer);
    void this.send();
    return done;
  }

  private async send() {
    if (this.held || this.running || !this.waiting) return; // the one that is running sends the newest when it ends
    this.waiting = false;
    this.running = true;
    const turn = this.turn;
    this.on.changed();
    try {
      const answer = await this.on.apply(this.state, this.wanted);
      const current = () => turn === this.turn;
      if (current()) {
        const goOn = !answer.lost.length || (await this.on.confirm(answer.lost));
        if (current()) {
          if (goOn) {
            this.state = this.on.applied(answer);
            this.wanted = this.state.settings;
          } else {
            this.accepted = false;
            this.wanted = this.state.settings;
          }
        }
      }
    } catch (e) {
      // refused, or the server didn't answer: the controls go back to the report as it is
      if (turn === this.turn) {
        this.accepted = false;
        this.wanted = this.state.settings;
        this.on.refused(e as Error);
      }
    } finally {
      this.running = false;
      this.settle();
    }
  }

  private settle() {
    if (this.waiting && !this.running) {
      // a change made meanwhile: after its own pause, or now when something waits for it
      if (this.idle.length) {
        clearTimeout(this.timer);
        void this.send();
      } else {
        clearTimeout(this.timer);
        this.timer = setTimeout(() => void this.send(), this.pause);
      }
    }
    if (!this.busy) this.idle.splice(0).forEach((r) => r(this.accepted));
    this.on.changed();
  }
}
