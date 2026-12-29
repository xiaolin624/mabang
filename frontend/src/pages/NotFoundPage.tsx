import { Button, Result } from 'antd';
import { Link } from 'react-router-dom';

export default function NotFoundPage() {
  return (
    <div className="page not-found">
      <Result
        status="404"
        title="页面不存在"
        subTitle="未找到该页面。当前 T1 工作台包含商品与货源目录和审计事件。"
        extra={(
          <Link to="/catalog">
            <Button type="primary">返回货源目录</Button>
          </Link>
        )}
      />
    </div>
  );
}
