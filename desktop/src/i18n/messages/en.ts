import { shellMessages } from './shell';
import { viewsMessages } from './views';
import { dialogsMessages } from './dialogs';
import { componentsMessages } from './components';
import { errorsMessages } from './errors';
import { coreMessages } from './core';
import { updateMessages } from './update';

export const en = {
  ...shellMessages,
  ...viewsMessages,
  ...dialogsMessages,
  ...componentsMessages,
  ...errorsMessages,
  ...coreMessages,
  ...updateMessages,
} as const;

export type MessageKey = keyof typeof en;
export type MessageValue = string | { one: string; other: string };

en satisfies Record<string, MessageValue>;
