CREATE ROLE finops_app LOGIN PASSWORD 'app';
CREATE ROLE finops_ai_agent LOGIN PASSWORD 'ai';
GRANT USAGE ON SCHEMA public TO finops_ai_agent;
