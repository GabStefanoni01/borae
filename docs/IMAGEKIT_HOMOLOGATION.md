## Homologação real do ImageKit

O backend usa duas variáveis de ambiente:

- `IMAGEKIT_PRIVATE_KEY`: chave privada da conta ImageKit (somente no backend).
- `IMAGEKIT_URL_ENDPOINT`: endpoint público da conta, usado para validar a URL devolvida no teste de integração.

Configure ambas no ambiente local ou no serviço de hospedagem. Não coloque valores reais em arquivos versionados, logs, frontend ou issues.

### Smoke test opt-in

Com as duas variáveis exportadas no ambiente do backend, execute:

```bash
cd backend
./mvnw -Dtest=ImageKitRestaurantObjectStorageIntegrationTest test
```

O teste cria uma imagem PNG mínima em uma pasta `_integration-tests`, confirma que o ImageKit devolveu um identificador e uma URL do endpoint configurado e tenta excluir o asset ao final. Sem as variáveis, o teste é abortado automaticamente e não bloqueia a suíte normal.

A homologação funcional do perfil ainda deve validar no ambiente de teste: upload de logo, substituição de logo/capa, inclusão de fotos, exibição das URLs no painel e na página pública, e exclusão. A execução do smoke test não substitui a verificação visual do frontend nem confirma a configuração das variáveis no Render.

