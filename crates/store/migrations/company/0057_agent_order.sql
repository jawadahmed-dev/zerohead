-- The order the owner gave the agents, as a JSON list of their ids. An agent that is not in it
-- comes after the others, the oldest first. Only how lists are drawn: nothing runs by it.
ALTER TABLE company_settings ADD COLUMN agent_order TEXT NOT NULL DEFAULT '[]';
